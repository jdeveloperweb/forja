package dev.forja.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.sun.net.httpserver.HttpServer;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;

import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;

class ForjaTelemetryTest {

	private final InMemorySpanExporter exporter = InMemorySpanExporter.create();

	private final SdkTracerProvider provider = SdkTracerProvider.builder()
		.addSpanProcessor(SimpleSpanProcessor.create(this.exporter))
		.build();

	@AfterEach
	void close() {
		this.provider.close();
	}

	private static ForjaEvent ev(String type, long t, Map<String, Object> data) {
		return new ForjaEvent(type, t, data);
	}

	/** The events of a real run: two model calls, one tool that passed and one that failed, a repair. */
	private void run(ForjaTelemetry telemetry, String runId) {
		AgentRunner.Request request = AgentRunner.Request.agent("assistant", "chat-42", "Anote: comprar pão",
				List.of(), "trigger:bot");
		long t0 = 1_700_000_000_000L;
		List.of(ev("run.started", 0, Map.of("runId", runId, "agent", "assistant", "input", "Anote: comprar pão",
				"session", "chat-42", "version", 3, "path", "")),
				ev("model.started", 10, Map.of("model", "qwen2.5:7b", "agent", "assistant", "path", "assistant/")),
				ev("model.completed", 900, Map.of("model", "qwen2.5:7b", "promptTokens", 812, "completionTokens", 40,
						"toolCalls", List.of("addTask", "sendMessage"), "path", "assistant/")),
				ev("tool.started", 905, Map.of("name", "addTask", "arguments", "{\"text\":\"comprar pão\"}", "block",
						"tasks", "agent", "assistant", "path", "assistant/")),
				ev("tool.completed", 930, Map.of("name", "addTask", "ok", true, "result", "Returned: ok", "path",
						"assistant/")),
				ev("tool.started", 931, Map.of("name", "lookup", "arguments", "{}", "path", "assistant/")),
				ev("tool.failed", 950, Map.of("name", "lookup", "error", "timeout", "path", "assistant/")),
				ev("repair", 951, Map.of("kind", "must-use", "detail", "segredo do usuário", "path", "")),
				ev("model.started", 960, Map.of("model", "openai/gpt-5-mini", "path", "assistant/")),
				ev("model.completed", 1500, Map.of("model", "openai/gpt-5-mini", "promptTokens", 900,
						"completionTokens", 12, "toolCalls", List.of(), "costUsd", 0.0003, "path", "assistant/")),
				ev("run.completed", 1510, Map.of("status", "completed", "output", "Anotado!", "model", "qwen2.5:7b",
						"promptTokens", 1712, "completionTokens", 52, "modelCalls", 2, "toolCalls", 2, "repairs", 1,
						"costUsd", 0.0003, "path", "")))
			.forEach(e -> telemetry.onEvent(runId, t0, request, e));
	}

	@Test
	void eachRunIsATreeWithTheGenAiAttributes() {
		run(new ForjaTelemetry(this.provider.get("test"), false), "run-1");
		List<SpanData> spans = this.exporter.getFinishedSpanItems();
		assertThat(spans).extracting(SpanData::getName)
			.containsExactlyInAnyOrder("invoke_agent assistant", "chat qwen2.5:7b", "execute_tool addTask",
					"execute_tool lookup", "chat gpt-5-mini");

		SpanData root = named(spans, "invoke_agent assistant");
		assertThat(root.getParentSpanContext().isValid()).isFalse();
		assertThat(spans).filteredOn(s -> s != root)
			.allSatisfy(s -> assertThat(s.getParentSpanId()).isEqualTo(root.getSpanId()))
			.allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(root.getTraceId()));
		assertThat(attr(root, "gen_ai.operation.name")).isEqualTo("invoke_agent");
		assertThat(attr(root, "gen_ai.agent.name")).isEqualTo("assistant");
		assertThat(attr(root, "gen_ai.agent.version")).isEqualTo("3");
		assertThat(attr(root, "gen_ai.conversation.id")).isEqualTo("chat-42");
		assertThat(attr(root, "forja.source")).isEqualTo("trigger:bot");
		assertThat(attr(root, "forja.status")).isEqualTo("completed");
		assertThat(root.getAttributes().get(AttributeKey.longKey("forja.repairs"))).isEqualTo(1L);
		assertThat(root.getAttributes().get(AttributeKey.doubleKey("forja.cost_usd"))).isEqualTo(0.0003);
		assertThat(root.getAttributes().get(AttributeKey.longKey("gen_ai.usage.input_tokens"))).isEqualTo(1712L);
		assertThat(root.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
		assertThat(root.getEvents()).extracting(e -> e.getName()).containsExactly("forja.repair");
		assertThat(root.getEndEpochNanos() - root.getStartEpochNanos()).isEqualTo(TimeUnit.MILLISECONDS.toNanos(1510));

		SpanData chat = named(spans, "chat qwen2.5:7b");
		assertThat(attr(chat, "gen_ai.operation.name")).isEqualTo("chat");
		assertThat(attr(chat, "gen_ai.request.model")).isEqualTo("qwen2.5:7b");
		assertThat(attr(chat, "gen_ai.provider.name")).isEqualTo("ollama");
		assertThat(chat.getAttributes().get(AttributeKey.longKey("gen_ai.usage.input_tokens"))).isEqualTo(812L);
		assertThat(chat.getAttributes().get(AttributeKey.longKey("gen_ai.usage.output_tokens"))).isEqualTo(40L);
		assertThat(chat.getAttributes().get(AttributeKey.stringArrayKey("gen_ai.response.finish_reasons")))
			.containsExactly("tool_calls");

		SpanData paid = named(spans, "chat gpt-5-mini");
		assertThat(attr(paid, "gen_ai.provider.name")).isEqualTo("openai");
		assertThat(attr(paid, "gen_ai.request.model")).isEqualTo("gpt-5-mini");

		SpanData tool = named(spans, "execute_tool addTask");
		assertThat(attr(tool, "gen_ai.tool.name")).isEqualTo("addTask");
		assertThat(attr(tool, "gen_ai.operation.name")).isEqualTo("execute_tool");
		assertThat(tool.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);

		SpanData failed = named(spans, "execute_tool lookup");
		assertThat(failed.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
		assertThat(attr(failed, "error.type")).isEqualTo("_OTHER");

		// privacy: no text unless asked for
		assertThat(spans).allSatisfy(s -> assertThat(s.getAttributes().asMap().keySet())
			.extracting(AttributeKey::getKey)
			.doesNotContain("gen_ai.input.messages", "gen_ai.output.messages", "gen_ai.tool.call.arguments",
					"gen_ai.tool.call.result", "forja.detail"));
		assertThat(spans.toString()).doesNotContain("comprar pão", "Anotado", "segredo");
	}

	@Test
	void textOnlyWhenCaptureContentIsOn() {
		run(new ForjaTelemetry(this.provider.get("test"), true), "run-2");
		List<SpanData> spans = this.exporter.getFinishedSpanItems();
		SpanData root = named(spans, "invoke_agent assistant");
		assertThat(attr(root, "gen_ai.input.messages")).contains("\"role\":\"user\"").contains("comprar pão");
		assertThat(attr(root, "gen_ai.output.messages")).contains("Anotado!");
		assertThat(attr(named(spans, "execute_tool addTask"), "gen_ai.tool.call.arguments")).contains("comprar pão");
		assertThat(attr(named(spans, "execute_tool addTask"), "gen_ai.tool.call.result")).isEqualTo("Returned: ok");
	}

	@Test
	void aFailedRunIsAnErrorAndClosesWhatWasOpen() {
		ForjaTelemetry telemetry = new ForjaTelemetry(this.provider.get("test"), false);
		AgentRunner.Request request = AgentRunner.Request.agent("coder", null, "x", List.of(), "api");
		telemetry.onEvent("r", 0, request, ev("run.started", 0, Map.of("agent", "coder", "path", "")));
		telemetry.onEvent("r", 0, request, ev("model.started", 1, Map.of("model", "qwen2.5:7b", "path", "coder/")));
		telemetry.onEvent("r", 0, request, ev("run.failed", 5, Map.of("status", "cancelled", "error",
				"Cancelled or timed out", "path", "")));
		List<SpanData> spans = this.exporter.getFinishedSpanItems();
		assertThat(spans).hasSize(2).allSatisfy(s -> assertThat(s.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR));
		assertThat(attr(named(spans, "invoke_agent coder"), "error.type")).isEqualTo("cancelled");
		assertThat(attr(named(spans, "invoke_agent coder"), "forja.status")).isEqualTo("cancelled");
	}

	@Test
	void flowStepsAndTeammatesNestUnderTheirCall() {
		ForjaTelemetry telemetry = new ForjaTelemetry(this.provider.get("test"), false);
		AgentRunner.Request request = AgentRunner.Request.flow("write-a-post", "x", "studio");
		telemetry.onEvent("f", 0, request, ev("run.started", 0, Map.of("flow", "write-a-post", "path", "")));
		telemetry.onEvent("f", 0, request, ev("step.started", 1, Map.of("step", "draft", "agent", "writer",
				"path", "flow/draft/")));
		telemetry.onEvent("f", 0, request, ev("model.started", 2, Map.of("model", "m", "path", "flow/draft/writer/")));
		telemetry.onEvent("f", 0, request, ev("tool.started", 3, Map.of("name", "researcher", "path", "flow/draft/writer/")));
		telemetry.onEvent("f", 0, request, ev("model.started", 4, Map.of("model", "r", "path",
				"flow/draft/writer/researcher/")));
		telemetry.onEvent("f", 0, request, ev("model.completed", 5, Map.of("model", "r", "path",
				"flow/draft/writer/researcher/")));
		telemetry.onEvent("f", 0, request, ev("tool.completed", 6, Map.of("name", "researcher", "ok", true,
				"path", "flow/draft/writer/")));
		telemetry.onEvent("f", 0, request, ev("model.completed", 7, Map.of("model", "m", "path", "flow/draft/writer/")));
		telemetry.onEvent("f", 0, request, ev("step.completed", 8, Map.of("step", "draft", "path", "flow/draft/")));
		telemetry.onEvent("f", 0, request, ev("run.completed", 9, Map.of("status", "completed", "model", "flow", "path", "")));
		List<SpanData> spans = this.exporter.getFinishedSpanItems();
		SpanData root = named(spans, "invoke_agent write-a-post");
		SpanData step = named(spans, "invoke_agent writer");
		SpanData mate = named(spans, "execute_tool researcher");
		assertThat(attr(root, "forja.flow")).isEqualTo("write-a-post");
		assertThat(step.getParentSpanId()).isEqualTo(root.getSpanId());
		assertThat(attr(step, "forja.step")).isEqualTo("draft");
		assertThat(named(spans, "chat m").getParentSpanId()).isEqualTo(step.getSpanId());
		assertThat(mate.getParentSpanId()).isEqualTo(step.getSpanId());
		assertThat(named(spans, "chat r").getParentSpanId()).isEqualTo(mate.getSpanId());
	}

	@Test
	void findsTheEndpointInPropertiesOrOtelVariables() {
		MockEnvironment env = new MockEnvironment();
		assertThat(ForjaTelemetryAutoConfiguration.tracesEndpoint(props(null), env)).isNull();
		assertThat(ForjaTelemetryAutoConfiguration.tracesEndpoint(props("http://localhost:4318/"), env))
			.isEqualTo("http://localhost:4318/v1/traces");
		env.setProperty("OTEL_EXPORTER_OTLP_ENDPOINT", "http://tempo:4318");
		assertThat(ForjaTelemetryAutoConfiguration.tracesEndpoint(props(null), env)).isEqualTo("http://tempo:4318/v1/traces");
		env.setProperty("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", "https://cloud.langfuse.com/api/public/otel/v1/traces");
		assertThat(ForjaTelemetryAutoConfiguration.tracesEndpoint(props(null), env))
			.isEqualTo("https://cloud.langfuse.com/api/public/otel/v1/traces");
		assertThat(ForjaTelemetryAutoConfiguration.headers("Authorization=Basic%20abc%3D,x-tenant = a"))
			.containsEntry("Authorization", "Basic abc=")
			.containsEntry("x-tenant", "a");
		assertThat(ForjaTelemetryAutoConfiguration.display("https://user:pw@host:4318/v1/traces?k=1"))
			.isEqualTo("https://host:4318/v1/traces");
	}

	/** The real exporter, against a collector of our own: OTLP/HTTP protobuf, with the headers. */
	@Test
	void exportsOtlpOverHttpAndNeverWaitsForADeadCollector() throws Exception {
		List<String> got = new CopyOnWriteArrayList<>();
		CountDownLatch received = new CountDownLatch(1);
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			byte[] body = exchange.getRequestBody().readAllBytes();
			got.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
					+ exchange.getRequestHeaders().getFirst("Content-Type") + " "
					+ exchange.getRequestHeaders().getFirst("Authorization") + " " + new String(body, java.nio.charset.StandardCharsets.ISO_8859_1));
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
			received.countDown();
		});
		server.start();
		try {
			String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/traces";
			try (SdkTracerProvider real = ForjaTelemetryAutoConfiguration.tracerProvider(endpoint,
					Map.of("Authorization", "Bearer t0k"), "forja-test")) {
				run(new ForjaTelemetry(real.get("dev.forja"), false), "run-otlp");
				real.forceFlush().join(10, TimeUnit.SECONDS);
			}
			assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();
			assertThat(got.get(0)).startsWith("POST /v1/traces application/x-protobuf Bearer t0k")
				.contains("invoke_agent assistant", "gen_ai.usage.input_tokens", "forja-test");
		}
		finally {
			server.stop(0);
		}

		// nothing listens on this port: the run's events still go through at once
		try (SdkTracerProvider dead = ForjaTelemetryAutoConfiguration.tracerProvider("http://127.0.0.1:9/v1/traces",
				Map.of(), "forja-test")) {
			ForjaTelemetry telemetry = new ForjaTelemetry(dead.get("dev.forja"), false);
			long t = System.nanoTime();
			for (int i = 0; i < 50; i++) {
				run(telemetry, "dead-" + i);
			}
			assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t)).isLessThan(2000);
		}
	}

	private static TelemetryProperties props(String endpoint) {
		return new TelemetryProperties(endpoint, null, null, false, null);
	}

	private static SpanData named(List<SpanData> spans, String name) {
		return spans.stream().filter(s -> s.getName().equals(name)).findFirst().orElseThrow(() -> new AssertionError(
				"no span " + name + " in " + spans.stream().map(SpanData::getName).toList()));
	}

	private static String attr(SpanData span, String key) {
		return span.getAttributes().get(AttributeKey.stringKey(key));
	}

}
