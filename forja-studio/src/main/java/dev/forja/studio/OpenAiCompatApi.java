package dev.forja.studio;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.ai.content.Media;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MimeType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.forja.flow.FlowStore;
import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.spec.AgentSpecStore;

/**
 * Every agent and flow behind the OpenAI chat completions API, so any client, SDK or tool
 * made for OpenAI can use them: point it at {@code http://host/forja/v1} and use the agent's
 * name as the model ({@code flow:name} for a flow).
 *
 * <ul>
 * <li>The conversation is kept by the agent when the request names a session, in the
 * {@code X-Forja-Session} header or the {@code user} field: then only the last message is
 * sent to it. Without a session, the earlier messages are passed along as context.</li>
 * <li>Images in {@code image_url} parts (data URLs) reach agents that have a vision model.</li>
 * <li>With {@code forja.api-key} set (or else {@code forja.password}), requests need
 * {@code Authorization: Bearer <key>}.</li>
 * </ul>
 */
@RestController
@RequestMapping("/forja/v1")
public class OpenAiCompatApi {

	private final AgentRunner runner;

	private final AgentSpecStore agents;

	private final FlowStore flows;

	private final String apiKey;

	private final String password;

	public OpenAiCompatApi(AgentRunner runner, AgentSpecStore agents, FlowStore flows,
			@Value("${forja.api-key:}") String apiKey, @Value("${forja.password:}") String password) {
		this.runner = runner;
		this.agents = agents;
		this.flows = flows;
		// a Studio with a password does not leave its agents open through this API
		this.apiKey = apiKey == null || apiKey.isBlank() ? password : apiKey;
		this.password = password;
	}

	@GetMapping("/models")
	public ResponseEntity<?> models(@RequestHeader(value = "Authorization", required = false) String auth) {
		if (!allowed(auth)) {
			return denied();
		}
		List<Map<String, Object>> data = new ArrayList<>();
		long now = System.currentTimeMillis() / 1000;
		this.agents.list().forEach(a -> data.add(Map.of("id", a.name(), "object", "model", "created", now,
				"owned_by", "forja", "description", a.description() == null ? "" : a.description())));
		this.flows.list().forEach(f -> data.add(Map.of("id", "flow:" + f.name(), "object", "model", "created", now,
				"owned_by", "forja", "description", f.description() == null ? "" : f.description())));
		return ResponseEntity.ok(Map.of("object", "list", "data", data));
	}

	@PostMapping(value = "/chat/completions")
	public Object chat(@RequestBody Map<String, Object> body,
			@RequestHeader(value = "Authorization", required = false) String auth,
			@RequestHeader(value = "X-Forja-Session", required = false) String sessionHeader) {
		if (!allowed(auth)) {
			return denied();
		}
		String model = String.valueOf(body.getOrDefault("model", ""));
		boolean isFlow = model.startsWith("flow:");
		String target = isFlow ? model.substring(5) : model;
		if (isFlow ? this.flows.find(target).isEmpty() : this.agents.find(target).isEmpty()) {
			return error(HttpStatus.NOT_FOUND, "The model '" + model
					+ "' is not an agent or flow of this Forja. GET /forja/v1/models lists them.", "model_not_found");
		}
		String session = sessionHeader != null && !sessionHeader.isBlank() ? sessionHeader
				: body.get("user") instanceof String u && !u.isBlank() ? u : null;
		List<Map<String, Object>> messages = messages(body.get("messages"));
		if (messages.isEmpty()) {
			return error(HttpStatus.BAD_REQUEST, "messages is required", "invalid_request_error");
		}
		Prompted prompt = prompt(messages, session != null || isFlow);
		AgentRunner.Request request = isFlow ? AgentRunner.Request.flow(target, prompt.text(), "openai-api")
				: AgentRunner.Request.agent(target, session, prompt.text(), prompt.images(), "openai-api");
		String id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
		if (Boolean.TRUE.equals(body.get("stream"))) {
			return stream(request, id, model, isFlow);
		}
		AgentRunner.Result result = this.runner.run(request, e -> {
		}, Duration.ofMinutes(10));
		if (!result.completed()) {
			return error(HttpStatus.BAD_GATEWAY, "The run " + result.record().status() + ": "
					+ result.record().error(), "run_failed");
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", id);
		out.put("object", "chat.completion");
		out.put("created", System.currentTimeMillis() / 1000);
		out.put("model", model);
		out.put("choices", List.of(Map.of("index", 0, "message", Map.of("role", "assistant", "content",
				result.output() == null ? "" : result.output()), "finish_reason", "stop")));
		out.put("usage", usage(result.record().promptTokens(), result.record().completionTokens()));
		out.put("forja", Map.of("runId", result.record().id(), "durationMs", result.record().durationMs()));
		return ResponseEntity.ok(out);
	}

	private SseEmitter stream(AgentRunner.Request request, String id, String model, boolean isFlow) {
		SseEmitter emitter = new SseEmitter(Duration.ofMinutes(15).toMillis());
		AtomicBoolean streamed = new AtomicBoolean();
		long created = System.currentTimeMillis() / 1000;
		this.runner.start(request, event -> {
			try {
				Map<String, Object> d = event.data();
				switch (event.type()) {
					case "run.started" -> send(emitter, chunk(id, model, created, Map.of("role", "assistant", "content", ""), null));
					case "model.started" -> {
						// a new model call writes a new answer: what came before was thinking out loud
					}
					case "text" -> {
						if (!isFlow && request.agent().equals(d.get("agent")) && d.get("delta") instanceof String delta
								&& !delta.isEmpty()) {
							streamed.set(true);
							send(emitter, chunk(id, model, created, Map.of("content", delta), null));
						}
					}
					case "run.completed" -> {
						if (!streamed.get()) {
							send(emitter, chunk(id, model, created, Map.of("content", String.valueOf(d.getOrDefault("output", ""))), null));
						}
						Map<String, Object> last = chunk(id, model, created, Map.of(), "stop");
						last.put("usage", usage(number(d.get("promptTokens")), number(d.get("completionTokens"))));
						send(emitter, last);
						emitter.send(SseEmitter.event().data("[DONE]", MediaType.TEXT_PLAIN));
						emitter.complete();
					}
					case "run.failed" -> {
						send(emitter, Map.of("error", Map.of("message", String.valueOf(d.getOrDefault("error", "The run failed")),
								"type", "run_failed")));
						emitter.send(SseEmitter.event().data("[DONE]", MediaType.TEXT_PLAIN));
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

	private static void send(SseEmitter emitter, Map<String, Object> data) throws IOException {
		emitter.send(SseEmitter.event().data(data, MediaType.APPLICATION_JSON));
	}

	private static Map<String, Object> chunk(String id, String model, long created, Map<String, Object> delta,
			String finish) {
		Map<String, Object> choice = new LinkedHashMap<>();
		choice.put("index", 0);
		choice.put("delta", delta);
		choice.put("finish_reason", finish);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", id);
		out.put("object", "chat.completion.chunk");
		out.put("created", created);
		out.put("model", model);
		out.put("choices", List.of(choice));
		return out;
	}

	private record Prompted(String text, List<Media> images) {
	}

	/** The last user message; without a session, the conversation before it goes along as context. */
	private static Prompted prompt(List<Map<String, Object>> messages, boolean agentRemembers) {
		int last = -1;
		for (int i = messages.size() - 1; i >= 0; i--) {
			if ("user".equals(messages.get(i).get("role"))) {
				last = i;
				break;
			}
		}
		if (last < 0) {
			throw new IllegalArgumentException("There is no user message");
		}
		List<Media> images = new ArrayList<>();
		String text = content(messages.get(last).get("content"), images);
		if (!agentRemembers) {
			StringBuilder before = new StringBuilder();
			for (int i = 0; i < last; i++) {
				String role = String.valueOf(messages.get(i).get("role"));
				if (role.equals("user") || role.equals("assistant")) {
					before.append(role).append(": ").append(content(messages.get(i).get("content"), null)).append('\n');
				}
			}
			if (!before.isEmpty()) {
				text = "The conversation so far:\n" + before + "\nNow the user says:\n" + text;
			}
		}
		return new Prompted(text, images);
	}

	@SuppressWarnings("unchecked")
	private static String content(Object content, List<Media> images) {
		if (content instanceof String s) {
			return s;
		}
		StringBuilder text = new StringBuilder();
		if (content instanceof List<?> parts) {
			for (Object part : parts) {
				if (!(part instanceof Map<?, ?> p)) {
					continue;
				}
				if ("text".equals(p.get("type"))) {
					text.append(p.get("text"));
				}
				else if ("image_url".equals(p.get("type")) && images != null
						&& p.get("image_url") instanceof Map<?, ?> img && img.get("url") instanceof String url
						&& url.startsWith("data:")) {
					int comma = url.indexOf(',');
					String mime = url.substring(5, comma).replace(";base64", "");
					images.add(new Media(MimeType.valueOf(mime),
							new ByteArrayResource(Base64.getDecoder().decode(url.substring(comma + 1)))));
				}
			}
		}
		return text.toString();
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> messages(Object value) {
		List<Map<String, Object>> out = new ArrayList<>();
		if (value instanceof List<?> list) {
			for (Object m : list) {
				if (m instanceof Map<?, ?> map) {
					out.add((Map<String, Object>) map);
				}
			}
		}
		return out;
	}

	private static Map<String, Object> usage(int prompt, int completion) {
		return Map.of("prompt_tokens", prompt, "completion_tokens", completion, "total_tokens", prompt + completion);
	}

	private static int number(Object value) {
		return value instanceof Number n ? n.intValue() : 0;
	}

	private boolean allowed(String auth) {
		if (this.apiKey == null || this.apiKey.isBlank()) {
			return true;
		}
		if (auth != null && auth.regionMatches(true, 0, "Basic ", 0, 6)) {
			// the Studio's own "try it" box: the browser sends the password it logged in with
			try {
				String decoded = new String(java.util.Base64.getDecoder().decode(auth.substring(6).trim()),
						java.nio.charset.StandardCharsets.UTF_8);
				String given = decoded.substring(decoded.indexOf(':') + 1);
				return same(given, this.password) || same(given, this.apiKey);
			}
			catch (IllegalArgumentException ex) {
				return false;
			}
		}
		return same(auth, "Bearer " + this.apiKey);
	}

	private static boolean same(String a, String b) {
		return a != null && b != null && !b.isBlank() && java.security.MessageDigest
			.isEqual(a.getBytes(java.nio.charset.StandardCharsets.UTF_8), b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	private static ResponseEntity<Map<String, Object>> denied() {
		return error(HttpStatus.UNAUTHORIZED, "Send Authorization: Bearer <forja.api-key>", "invalid_api_key");
	}

	private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message, String code) {
		return ResponseEntity.status(status)
			.body(Map.of("error", Map.of("message", message, "type", code, "code", code)));
	}

}
