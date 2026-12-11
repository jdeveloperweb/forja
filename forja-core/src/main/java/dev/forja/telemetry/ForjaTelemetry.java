package dev.forja.telemetry;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import tools.jackson.databind.json.JsonMapper;

import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;

/**
 * Turns the events of each run into OpenTelemetry spans, following the GenAI semantic
 * conventions, so Jaeger, Grafana Tempo or Langfuse show every run as a tree:
 *
 * <pre>
 * invoke_agent assistant            (the run: agent, version, source, session, status, cost, repairs)
 * ├── chat qwen2.5:7b               (each model call: model, provider, tokens)
 * ├── execute_tool addTask          (each tool call: name, error when it failed)
 * └── chat qwen2.5:7b
 * </pre>
 *
 * Spans are built from the events after they happen (with their real start and end times),
 * so a slow or absent collector never slows a run down. The text of messages, tool arguments
 * and results only goes out with {@code captureContent}.
 */
public class ForjaTelemetry implements AgentRunner.RunListener {

	// GenAI semantic conventions (https://opentelemetry.io/docs/specs/semconv/gen-ai/)
	static final AttributeKey<String> OPERATION = AttributeKey.stringKey("gen_ai.operation.name");

	static final AttributeKey<String> PROVIDER = AttributeKey.stringKey("gen_ai.provider.name");

	static final AttributeKey<String> AGENT_NAME = AttributeKey.stringKey("gen_ai.agent.name");

	static final AttributeKey<String> AGENT_ID = AttributeKey.stringKey("gen_ai.agent.id");

	static final AttributeKey<String> AGENT_VERSION = AttributeKey.stringKey("gen_ai.agent.version");

	static final AttributeKey<String> CONVERSATION = AttributeKey.stringKey("gen_ai.conversation.id");

	static final AttributeKey<String> REQUEST_MODEL = AttributeKey.stringKey("gen_ai.request.model");

	static final AttributeKey<String> RESPONSE_MODEL = AttributeKey.stringKey("gen_ai.response.model");

	static final AttributeKey<List<String>> FINISH_REASONS = AttributeKey.stringArrayKey("gen_ai.response.finish_reasons");

	static final AttributeKey<Long> INPUT_TOKENS = AttributeKey.longKey("gen_ai.usage.input_tokens");

	static final AttributeKey<Long> OUTPUT_TOKENS = AttributeKey.longKey("gen_ai.usage.output_tokens");

	static final AttributeKey<String> TOOL_NAME = AttributeKey.stringKey("gen_ai.tool.name");

	static final AttributeKey<String> TOOL_TYPE = AttributeKey.stringKey("gen_ai.tool.type");

	static final AttributeKey<String> TOOL_ARGUMENTS = AttributeKey.stringKey("gen_ai.tool.call.arguments");

	static final AttributeKey<String> TOOL_RESULT = AttributeKey.stringKey("gen_ai.tool.call.result");

	static final AttributeKey<String> INPUT_MESSAGES = AttributeKey.stringKey("gen_ai.input.messages");

	static final AttributeKey<String> OUTPUT_MESSAGES = AttributeKey.stringKey("gen_ai.output.messages");

	static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

	// Forja's own
	static final AttributeKey<String> RUN_ID = AttributeKey.stringKey("forja.run.id");

	static final AttributeKey<String> SOURCE = AttributeKey.stringKey("forja.source");

	static final AttributeKey<String> FLOW = AttributeKey.stringKey("forja.flow");

	static final AttributeKey<String> STATUS = AttributeKey.stringKey("forja.status");

	static final AttributeKey<Double> COST = AttributeKey.doubleKey("forja.cost_usd");

	static final AttributeKey<Long> REPAIRS = AttributeKey.longKey("forja.repairs");

	static final AttributeKey<Long> MODEL_CALLS = AttributeKey.longKey("forja.model_calls");

	static final AttributeKey<Long> TOOL_CALLS = AttributeKey.longKey("forja.tool_calls");

	static final AttributeKey<String> AGENT = AttributeKey.stringKey("forja.agent");

	static final AttributeKey<String> STEP = AttributeKey.stringKey("forja.step");

	static final AttributeKey<String> BLOCK = AttributeKey.stringKey("forja.tool.block");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final int MAX_CONTENT = 8000;

	private final Tracer tracer;

	private final boolean captureContent;

	private final Map<String, RunSpans> runs = new ConcurrentHashMap<>();

	public ForjaTelemetry(Tracer tracer, boolean captureContent) {
		this.tracer = tracer;
		this.captureContent = captureContent;
	}

	public boolean capturesContent() {
		return this.captureContent;
	}

	@Override
	public void onEvent(String runId, long startedAt, AgentRunner.Request request, ForjaEvent event) {
		long at = startedAt + event.t();
		Map<String, Object> d = event.data();
		if ("run.started".equals(event.type())) {
			this.runs.put(runId, startRun(runId, at, request, d));
			return;
		}
		RunSpans run = this.runs.get(runId);
		if (run == null) {
			return;
		}
		String path = str(d.get("path"));
		synchronized (run) {
			switch (event.type()) {
				case "model.started" -> {
					String model = str(d.get("model"));
					Span span = child(run, path, "chat " + modelName(model), SpanKind.CLIENT, at)
						.setAttribute(OPERATION, "chat")
						.setAttribute(REQUEST_MODEL, modelName(model))
						.setAttribute(PROVIDER, provider(model))
						.setAttribute(AGENT, str(d.get("agent")))
						.startSpan();
					run.models.computeIfAbsent(path, k -> new ArrayDeque<>()).push(span);
				}
				case "model.completed" -> {
					Span span = pop(run.models, path);
					if (span != null) {
						span.setAttribute(RESPONSE_MODEL, modelName(str(d.get("model"))));
						span.setAttribute(INPUT_TOKENS, num(d.get("promptTokens")));
						span.setAttribute(OUTPUT_TOKENS, num(d.get("completionTokens")));
						Object calls = d.get("toolCalls");
						boolean tools = calls instanceof Collection<?> c && !c.isEmpty();
						span.setAttribute(FINISH_REASONS, List.of(tools ? "tool_calls" : "stop"));
						if (d.get("costUsd") instanceof Number cost) {
							span.setAttribute(COST, cost.doubleValue());
						}
						span.end(at, TimeUnit.MILLISECONDS);
					}
				}
				case "model.failed" -> {
					Span span = pop(run.models, path);
					if (span != null) {
						fail(span, "_OTHER", str(d.get("error")));
						span.end(at, TimeUnit.MILLISECONDS);
					}
				}
				case "tool.started" -> {
					String name = str(d.get("name"));
					SpanBuilder b = child(run, path, "execute_tool " + name, SpanKind.INTERNAL, at)
						.setAttribute(OPERATION, "execute_tool")
						.setAttribute(TOOL_NAME, name)
						.setAttribute(TOOL_TYPE, "function")
						.setAttribute(AGENT, str(d.get("agent")))
						.setAttribute(BLOCK, str(d.get("block")));
					if (this.captureContent) {
						b.setAttribute(TOOL_ARGUMENTS, clip(str(d.get("arguments"))));
					}
					Span span = b.startSpan();
					run.tools.computeIfAbsent(path + "\u0000" + name, k -> new ArrayDeque<>()).push(span);
					run.containers.put(span, new String[] { path, name });
				}
				case "tool.completed" -> {
					Span span = pop(run.tools, path + "\u0000" + str(d.get("name")));
					if (span != null) {
						run.containers.remove(span);
						if (Boolean.FALSE.equals(d.get("ok"))) {
							fail(span, "tool_error", "The tool answered with an error");
						}
						if (this.captureContent) {
							span.setAttribute(TOOL_RESULT, clip(str(d.get("result"))));
						}
						span.end(at, TimeUnit.MILLISECONDS);
					}
				}
				case "tool.failed" -> {
					Span span = pop(run.tools, path + "\u0000" + str(d.get("name")));
					if (span != null) {
						run.containers.remove(span);
						fail(span, "_OTHER", str(d.get("error")));
						span.end(at, TimeUnit.MILLISECONDS);
					}
				}
				case "step.started" -> {
					// a flow step: its agent's calls nest under it
					String step = str(d.get("step"));
					String base = path.endsWith(step + "/") ? path.substring(0, path.length() - step.length() - 1) : path;
					Span span = child(run, base, "invoke_agent " + str(d.get("agent")), SpanKind.INTERNAL, at)
						.setAttribute(OPERATION, "invoke_agent")
						.setAttribute(AGENT_NAME, str(d.get("agent")))
						.setAttribute(STEP, step)
						.startSpan();
					run.steps.put(path, span);
					run.containers.put(span, new String[] { base, step });
				}
				case "step.completed" -> {
					Span span = run.steps.remove(path);
					if (span != null) {
						run.containers.remove(span);
						span.end(at, TimeUnit.MILLISECONDS);
					}
				}
				case "repair", "model.escalated", "confirm.required", "approve.required", "route" -> {
					AttributesBuilder a = Attributes.builder();
					d.forEach((k, v) -> {
						if (k.equals("kind") || k.equals("from") || k.equals("to") || k.equals("tool")
								|| k.equals("step") || k.equals("model") || k.equals("decision")) {
							a.put("forja." + k, str(v));
						}
						else if (this.captureContent && (k.equals("detail") || k.equals("reason"))) {
							a.put("forja." + k, clip(str(v)));
						}
					});
					run.root.addEvent("forja." + event.type(), a.build(), at, TimeUnit.MILLISECONDS);
				}
				case "run.completed", "run.failed" -> {
					endRun(run, at, d, "run.completed".equals(event.type()));
					this.runs.remove(runId);
				}
				default -> {
				}
			}
		}
	}

	private RunSpans startRun(String runId, long at, AgentRunner.Request request, Map<String, Object> d) {
		boolean flow = d.get("flow") != null;
		String name = str(flow ? d.get("flow") : d.get("agent"));
		SpanBuilder b = this.tracer.spanBuilder("invoke_agent " + name)
			.setNoParent()
			.setSpanKind(SpanKind.INTERNAL)
			.setStartTimestamp(at, TimeUnit.MILLISECONDS)
			.setAttribute(OPERATION, "invoke_agent")
			.setAttribute(AGENT_NAME, name)
			.setAttribute(AGENT_ID, name)
			.setAttribute(RUN_ID, runId)
			.setAttribute(SOURCE, request.source() == null ? "" : request.source());
		if (flow) {
			b.setAttribute(FLOW, name);
		}
		if (d.get("version") != null) {
			b.setAttribute(AGENT_VERSION, str(d.get("version")));
		}
		if (request.session() != null && !request.session().isBlank()) {
			b.setAttribute(CONVERSATION, request.session());
		}
		if (request.modelOverride() != null && !request.modelOverride().isBlank()) {
			b.setAttribute(REQUEST_MODEL, modelName(request.modelOverride()));
		}
		if (this.captureContent) {
			b.setAttribute(INPUT_MESSAGES, messages("user", str(d.get("input"))));
		}
		return new RunSpans(b.startSpan());
	}

	private void endRun(RunSpans run, long at, Map<String, Object> d, boolean completed) {
		// whatever is still open ended with the run
		for (Deque<Span> open : run.models.values()) {
			open.forEach(s -> {
				fail(s, "_OTHER", "The run ended during this call");
				s.end(at, TimeUnit.MILLISECONDS);
			});
		}
		run.steps.values().forEach(s -> {
			fail(s, "_OTHER", "The run ended during this step");
			s.end(at, TimeUnit.MILLISECONDS);
		});
		for (Deque<Span> open : run.tools.values()) {
			open.forEach(s -> {
				fail(s, "_OTHER", "The run ended during this call");
				s.end(at, TimeUnit.MILLISECONDS);
			});
		}
		Span root = run.root;
		String status = str(d.get("status"));
		root.setAttribute(STATUS, status);
		String model = str(d.get("model"));
		if (!model.isBlank() && !"flow".equals(model)) {
			root.setAttribute(REQUEST_MODEL, modelName(model));
			root.setAttribute(PROVIDER, provider(model));
		}
		root.setAttribute(INPUT_TOKENS, num(d.get("promptTokens")));
		root.setAttribute(OUTPUT_TOKENS, num(d.get("completionTokens")));
		root.setAttribute(MODEL_CALLS, num(d.get("modelCalls")));
		root.setAttribute(TOOL_CALLS, num(d.get("toolCalls")));
		root.setAttribute(REPAIRS, num(d.get("repairs")));
		if (d.get("costUsd") instanceof Number cost) {
			root.setAttribute(COST, cost.doubleValue());
		}
		if (this.captureContent && completed) {
			root.setAttribute(OUTPUT_MESSAGES, messages("assistant", str(d.get("output"))));
		}
		if (!completed) {
			fail(root, status.isBlank() ? "failed" : status, str(d.get("error")));
		}
		root.end(at, TimeUnit.MILLISECONDS);
	}

	/**
	 * A child of the run, or of the open step or teammate call this path runs inside: a context
	 * path is a chain of segments, and the work of a teammate or a step goes on under a segment
	 * named after it.
	 */
	private SpanBuilder child(RunSpans run, String path, String name, SpanKind kind, long at) {
		Span parent = run.root;
		int best = -1;
		for (Map.Entry<Span, String[]> e : run.containers.entrySet()) {
			String base = e.getValue()[0];
			if (!path.startsWith(base) || path.length() == base.length() || base.length() < best) {
				continue;
			}
			String rest = path.substring(base.length());
			int slash = rest.indexOf('/');
			String segment = slash < 0 ? rest : rest.substring(0, slash);
			if (segment.contains(e.getValue()[1])) {
				parent = e.getKey();
				best = base.length();
			}
		}
		return this.tracer.spanBuilder(name)
			.setParent(Context.root().with(parent))
			.setSpanKind(kind)
			.setStartTimestamp(at, TimeUnit.MILLISECONDS);
	}

	private static Span pop(Map<String, Deque<Span>> open, String key) {
		Deque<Span> q = open.get(key);
		return q == null || q.isEmpty() ? null : q.pop();
	}

	private static void fail(Span span, String type, String message) {
		span.setAttribute(ERROR_TYPE, type);
		span.setStatus(StatusCode.ERROR, message == null ? "" : clip(message));
	}

	/** {@code openai/gpt-5-mini} is gpt-5-mini from openai; a bare name is a local Ollama model. */
	static String provider(String model) {
		int slash = model == null ? -1 : model.indexOf('/');
		return slash > 0 ? model.substring(0, slash) : "ollama";
	}

	static String modelName(String model) {
		int slash = model == null ? -1 : model.indexOf('/');
		return slash > 0 ? model.substring(slash + 1) : model == null ? "" : model;
	}

	private static String messages(String role, String text) {
		return JSON.writeValueAsString(List.of(Map.of("role", role, "parts",
				List.of(Map.of("type", "text", "content", clip(text))))));
	}

	private static String clip(String s) {
		return s.length() > MAX_CONTENT ? s.substring(0, MAX_CONTENT) + "…" : s;
	}

	private static String str(Object o) {
		return o == null ? "" : String.valueOf(o);
	}

	private static long num(Object o) {
		return o instanceof Number n ? n.longValue() : 0;
	}

	/** The open spans of one run. */
	private static final class RunSpans {

		final Span root;

		final Map<String, Deque<Span>> models = new HashMap<>();

		final Map<String, Deque<Span>> tools = new HashMap<>();

		final Map<String, Span> steps = new HashMap<>();

		/** Each open tool call or step, with the path it was called at and its name (teammates, steps). */
		final Map<Span, String[]> containers = new HashMap<>();

		RunSpans(Span root) {
			this.root = root;
		}

	}

}
