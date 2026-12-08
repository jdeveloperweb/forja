package dev.forja.studio;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.forja.flow.FlowStore;
import dev.forja.run.AgentRunner;
import dev.forja.spec.AgentSpecStore;

/**
 * The agents and flows of this Forja behind the Anthropic Messages API, so clients made for
 * Claude talk to them too: point the SDK's base URL at {@code /forja/anthropic} and use the
 * agent's name as the model ({@code flow:<name>} for a flow).
 * <ul>
 * <li>{@code metadata.user_id} or the {@code X-Forja-Session} header keeps a conversation.</li>
 * <li>The key goes in {@code x-api-key} (or {@code Authorization: Bearer}), the same one as the
 * OpenAI-compatible API.</li>
 * <li>{@code system} is passed to the agent as extra instructions; its own instructions stay.</li>
 * </ul>
 */
@RestController
@RequestMapping("/forja/anthropic/v1")
public class AnthropicCompatApi {

	private final AgentRunner runner;

	private final AgentSpecStore agents;

	private final FlowStore flows;

	private final OpenAiCompatApi openai;

	public AnthropicCompatApi(AgentRunner runner, AgentSpecStore agents, FlowStore flows, OpenAiCompatApi openai) {
		this.runner = runner;
		this.agents = agents;
		this.flows = flows;
		this.openai = openai;
	}

	@GetMapping("/models")
	public ResponseEntity<?> models(@RequestHeader(value = "x-api-key", required = false) String key,
			@RequestHeader(value = "Authorization", required = false) String auth) {
		if (!allowed(key, auth)) {
			return denied();
		}
		String now = Instant.now().toString();
		List<Map<String, Object>> data = new ArrayList<>();
		this.agents.list().forEach(a -> data.add(Map.of("type", "model", "id", a.name(), "display_name", a.name(), "created_at", now)));
		this.flows.list().forEach(f -> data.add(Map.of("type", "model", "id", "flow:" + f.name(), "display_name", f.name(), "created_at", now)));
		return ResponseEntity.ok(Map.of("data", data, "has_more", false,
				"first_id", data.isEmpty() ? "" : data.get(0).get("id"), "last_id", data.isEmpty() ? "" : data.get(data.size() - 1).get("id")));
	}

	@PostMapping("/messages")
	public Object messages(@RequestBody Map<String, Object> body,
			@RequestHeader(value = "x-api-key", required = false) String key,
			@RequestHeader(value = "Authorization", required = false) String auth,
			@RequestHeader(value = "X-Forja-Session", required = false) String sessionHeader) {
		if (!allowed(key, auth)) {
			return denied();
		}
		String model = String.valueOf(body.getOrDefault("model", ""));
		boolean isFlow = model.startsWith("flow:");
		String target = isFlow ? model.substring(5) : model;
		if (isFlow ? this.flows.find(target).isEmpty() : this.agents.find(target).isEmpty()) {
			return error(HttpStatus.NOT_FOUND, "not_found_error", "The model '" + model
					+ "' is not an agent or flow of this Forja. GET /forja/anthropic/v1/models lists them.");
		}
		String session = sessionHeader != null && !sessionHeader.isBlank() ? sessionHeader
				: body.get("metadata") instanceof Map<?, ?> meta && meta.get("user_id") instanceof String u && !u.isBlank() ? u : null;
		List<Map<String, Object>> messages = toOpenAi(body.get("messages"));
		if (messages.isEmpty()) {
			return error(HttpStatus.BAD_REQUEST, "invalid_request_error", "messages: at least one message is required");
		}
		OpenAiCompatApi.Prompted prompt;
		try {
			prompt = OpenAiCompatApi.prompt(messages, session != null || isFlow);
		}
		catch (IllegalArgumentException ex) {
			return error(HttpStatus.BAD_REQUEST, "invalid_request_error", ex.getMessage());
		}
		String text = prompt.text();
		String system = system(body.get("system"));
		if (!system.isBlank()) {
			text = "Extra instructions from the caller:\n" + system + "\n\n" + text;
		}
		AgentRunner.Request request = isFlow ? AgentRunner.Request.flow(target, text, "anthropic-api")
				: AgentRunner.Request.agent(target, session, text, prompt.images(), "anthropic-api");
		String id = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
		if (Boolean.TRUE.equals(body.get("stream"))) {
			return stream(request, id, model, isFlow);
		}
		AgentRunner.Result result = this.runner.run(request, e -> {
		}, Duration.ofMinutes(10));
		if (!result.completed()) {
			return error(HttpStatus.INTERNAL_SERVER_ERROR, "api_error",
					"The run " + result.record().status() + ": " + result.record().error());
		}
		Map<String, Object> out = message(id, model);
		out.put("content", List.of(Map.of("type", "text", "text", result.output() == null ? "" : result.output())));
		out.put("stop_reason", "end_turn");
		out.put("usage", Map.of("input_tokens", result.record().promptTokens(), "output_tokens", result.record().completionTokens()));
		out.put("forja", Map.of("runId", result.record().id(), "durationMs", result.record().durationMs()));
		return ResponseEntity.ok(out);
	}

	private SseEmitter stream(AgentRunner.Request request, String id, String model, boolean isFlow) {
		SseEmitter emitter = new SseEmitter(Duration.ofMinutes(15).toMillis());
		AtomicBoolean streamed = new AtomicBoolean();
		AtomicInteger outTokens = new AtomicInteger();
		this.runner.start(request, event -> {
			try {
				Map<String, Object> d = event.data();
				switch (event.type()) {
					case "run.started" -> {
						Map<String, Object> m = message(id, model);
						m.put("content", List.of());
						m.put("usage", Map.of("input_tokens", 0, "output_tokens", 0));
						send(emitter, "message_start", Map.of("type", "message_start", "message", m));
						send(emitter, "content_block_start", Map.of("type", "content_block_start", "index", 0,
								"content_block", Map.of("type", "text", "text", "")));
						send(emitter, "ping", Map.of("type", "ping"));
					}
					case "text" -> {
						if (!isFlow && request.agent().equals(d.get("agent")) && d.get("delta") instanceof String delta
								&& !delta.isEmpty()) {
							streamed.set(true);
							send(emitter, "content_block_delta", delta(delta));
						}
					}
					case "run.completed" -> {
						if (!streamed.get()) {
							send(emitter, "content_block_delta", delta(String.valueOf(d.getOrDefault("output", ""))));
						}
						if (d.get("completionTokens") instanceof Number n) {
							outTokens.set(n.intValue());
						}
						send(emitter, "content_block_stop", Map.of("type", "content_block_stop", "index", 0));
						Map<String, Object> stop = new LinkedHashMap<>();
						stop.put("stop_reason", "end_turn");
						stop.put("stop_sequence", null);
						send(emitter, "message_delta", Map.of("type", "message_delta", "delta", stop,
								"usage", Map.of("output_tokens", outTokens.get())));
						send(emitter, "message_stop", Map.of("type", "message_stop"));
						emitter.complete();
					}
					case "run.failed" -> {
						send(emitter, "error", Map.of("type", "error", "error", Map.of("type", "api_error", "message",
								String.valueOf(d.getOrDefault("error", "The run failed")))));
						emitter.complete();
					}
					default -> {
					}
				}
			}
			catch (IOException | IllegalStateException ex) {
				throw new IllegalStateException("client gone", ex);
			}
		});
		return emitter;
	}

	private static Map<String, Object> delta(String text) {
		return Map.of("type", "content_block_delta", "index", 0, "delta", Map.of("type", "text_delta", "text", text));
	}

	private static Map<String, Object> message(String id, String model) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", id);
		m.put("type", "message");
		m.put("role", "assistant");
		m.put("model", model);
		m.put("stop_reason", null);
		m.put("stop_sequence", null);
		return m;
	}

	private static void send(SseEmitter emitter, String name, Map<String, Object> data) throws IOException {
		emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
	}

	/** Anthropic content blocks into the OpenAI shape the shared prompt builder reads. */
	private static List<Map<String, Object>> toOpenAi(Object value) {
		List<Map<String, Object>> out = new ArrayList<>();
		if (!(value instanceof List<?> list)) {
			return out;
		}
		for (Object m : list) {
			if (!(m instanceof Map<?, ?> msg)) {
				continue;
			}
			Object content = msg.get("content");
			if (content instanceof List<?> blocks) {
				List<Map<String, Object>> parts = new ArrayList<>();
				for (Object b : blocks) {
					if (!(b instanceof Map<?, ?> block)) {
						continue;
					}
					if ("text".equals(block.get("type"))) {
						parts.add(Map.of("type", "text", "text", String.valueOf(block.get("text"))));
					}
					else if ("tool_result".equals(block.get("type"))) {
						parts.add(Map.of("type", "text", "text", system(block.get("content"))));
					}
					else if ("image".equals(block.get("type")) && block.get("source") instanceof Map<?, ?> src
							&& "base64".equals(src.get("type"))) {
						parts.add(Map.of("type", "image_url", "image_url",
								Map.of("url", "data:" + src.get("media_type") + ";base64," + src.get("data"))));
					}
				}
				content = parts;
			}
			Map<String, Object> converted = new LinkedHashMap<>();
			converted.put("role", String.valueOf(msg.get("role")));
			converted.put("content", content);
			out.add(converted);
		}
		return out;
	}

	/** A system prompt (or tool result) given as a string or as text blocks. */
	private static String system(Object value) {
		if (value instanceof String s) {
			return s;
		}
		StringBuilder text = new StringBuilder();
		if (value instanceof List<?> blocks) {
			for (Object b : blocks) {
				if (b instanceof Map<?, ?> block && "text".equals(block.get("type"))) {
					text.append(block.get("text")).append('\n');
				}
			}
		}
		return text.toString().strip();
	}

	private boolean allowed(String key, String auth) {
		return this.openai.allowed(key != null && !key.isBlank() ? "Bearer " + key : auth);
	}

	private static ResponseEntity<Map<String, Object>> denied() {
		return error(HttpStatus.UNAUTHORIZED, "authentication_error", "Send x-api-key: <forja.api-key or forja.password>");
	}

	private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message) {
		return ResponseEntity.status(status).body(Map.of("type", "error", "error", Map.of("type", type, "message", message)));
	}

}
