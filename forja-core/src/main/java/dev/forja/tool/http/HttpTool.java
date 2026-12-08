package dev.forja.tool.http;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import dev.forja.secret.Secrets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Runs an {@link HttpToolSpec}: fills the templates, calls the API, hands the answer to the model. */
public class HttpTool implements ToolCallback {

	private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}\\}");

	private static final Set<String> WITH_BODY = Set.of("POST", "PUT", "PATCH");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final HttpClient CLIENT = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private final HttpToolSpec spec;

	private final Secrets secrets;

	private final ToolDefinition definition;

	public HttpTool(HttpToolSpec spec, Secrets secrets) {
		this.spec = spec;
		this.secrets = secrets;
		this.definition = ToolDefinition.builder()
			.name(toolName(spec.name()))
			.description(spec.description())
			.inputSchema(schema(spec))
			.build();
	}

	/** {@code github-repo} becomes {@code githubRepo}: the shape models call best. */
	public static String toolName(String name) {
		StringBuilder out = new StringBuilder();
		boolean up = false;
		for (char c : name.toCharArray()) {
			if (c == '-') {
				up = true;
			}
			else {
				out.append(up ? Character.toUpperCase(c) : c);
				up = false;
			}
		}
		return out.toString();
	}

	@Override
	public ToolDefinition getToolDefinition() {
		return this.definition;
	}

	@Override
	public String call(String toolInput) {
		return trial(arguments(toolInput)).result();
	}

	/** One call, with everything the Studio shows when you try the tool. */
	public record Trial(String method, String url, Map<String, String> headers, String body, int status, long ms,
			String response, String result, String error) {
	}

	public Trial trial(Map<String, Object> args) {
		long start = System.currentTimeMillis();
		String url = fill(this.spec.url(), args, v -> URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20"));
		Map<String, String> headers = new LinkedHashMap<>();
		this.spec.headers().forEach((k, v) -> headers.put(k, fill(v, args, UnaryOperator.identity())));
		String body = null;
		if (WITH_BODY.contains(this.spec.method())) {
			if (this.spec.body() == null || this.spec.body().isBlank()) {
				body = JSON.writeValueAsString(args);
				headers.putIfAbsent("Content-Type", "application/json");
			}
			else {
				boolean json = this.spec.body().strip().startsWith("{") || this.spec.body().strip().startsWith("[");
				body = fill(this.spec.body(), args, json ? HttpTool::jsonEscape : UnaryOperator.identity());
				if (json) {
					headers.putIfAbsent("Content-Type", "application/json");
				}
			}
		}
		String shownUrl = this.secrets.hide(url);
		Map<String, String> shownHeaders = new LinkedHashMap<>();
		headers.forEach((k, v) -> shownHeaders.put(k, this.secrets.hide(v)));
		String shownBody = this.secrets.hide(body);
		try {
			HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(this.secrets.resolve(url)))
				.timeout(Duration.ofSeconds(this.spec.timeoutSeconds()))
				.header("User-Agent", "Forja/0.1 (agent tool)")
				.method(this.spec.method(), body == null ? HttpRequest.BodyPublishers.noBody()
						: HttpRequest.BodyPublishers.ofString(this.secrets.resolve(body)));
			for (Map.Entry<String, String> h : headers.entrySet()) {
				request.header(h.getKey(), this.secrets.resolve(h.getValue()));
			}
			HttpResponse<String> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
			long ms = System.currentTimeMillis() - start;
			String raw = response.body() == null ? "" : response.body();
			String kept = pick(raw, this.spec.pick());
			if (kept.length() > this.spec.maxChars()) {
				kept = kept.substring(0, this.spec.maxChars()) + "\n[cut at " + this.spec.maxChars() + " characters]";
			}
			String result = response.statusCode() < 400 ? kept
					: "The API answered HTTP " + response.statusCode() + ": " + kept;
			return new Trial(this.spec.method(), shownUrl, shownHeaders, shownBody, response.statusCode(), ms,
					raw.length() > 20_000 ? raw.substring(0, 20_000) : raw, result, null);
		}
		catch (Exception ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			String error = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
			return new Trial(this.spec.method(), shownUrl, shownHeaders, shownBody, 0,
					System.currentTimeMillis() - start, "", "The call to the API failed: " + error, error);
		}
	}

	private Map<String, Object> arguments(String input) {
		Map<String, Object> args = new LinkedHashMap<>();
		if (input == null || input.isBlank()) {
			return args;
		}
		JsonNode node = JSON.readTree(input);
		if (node instanceof ObjectNode object) {
			object.properties().forEach(e -> args.put(e.getKey(),
					e.getValue().isValueNode() ? e.getValue().asString() : e.getValue().toString()));
		}
		return args;
	}

	private static String fill(String template, Map<String, Object> args, UnaryOperator<String> encode) {
		if (template == null) {
			return null;
		}
		Matcher m = PLACEHOLDER.matcher(template);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			Object value = args.get(m.group(1));
			m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : encode.apply(String.valueOf(value))));
		}
		m.appendTail(out);
		return out.toString();
	}

	private static String jsonEscape(String value) {
		String quoted = JSON.writeValueAsString(value);
		return quoted.substring(1, quoted.length() - 1);
	}

	/** Keeps the part of a JSON answer at {@code path} (dots, numbers for list items). */
	static String pick(String raw, String path) {
		if (path == null || path.isBlank()) {
			return raw;
		}
		try {
			JsonNode node = JSON.readTree(raw);
			for (String part : path.strip().split("\\.")) {
				node = part.matches("\\d+") && node.isArray() ? node.path(Integer.parseInt(part)) : node.path(part);
			}
			return node.isMissingNode() ? raw : node.isValueNode() ? node.asString() : node.toPrettyString();
		}
		catch (RuntimeException ex) {
			return raw;
		}
	}

	static String schema(HttpToolSpec spec) {
		ObjectNode schema = JSON.createObjectNode();
		schema.put("type", "object");
		ObjectNode props = schema.putObject("properties");
		var required = schema.putArray("required");
		for (HttpToolSpec.Param p : spec.params()) {
			ObjectNode prop = props.putObject(p.name());
			prop.put("type", p.type().toLowerCase(Locale.ROOT));
			if (p.description() != null && !p.description().isBlank()) {
				prop.put("description", p.description());
			}
			if (Boolean.TRUE.equals(p.required())) {
				required.add(p.name());
			}
		}
		return schema.toString();
	}

}
