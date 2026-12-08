package dev.forja.tool.script;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.graalvm.polyglot.HostAccess;
import org.springframework.jdbc.core.simple.JdbcClient;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only door from a tool script to the world: HTTP, keys, its own memory, the other tools
 * and the models. Every answer is a string (JSON where it has structure), so nothing of Java
 * leaks into the sandbox.
 */
public final class ScriptHost {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final HttpClient CLIENT = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private static final int MAX_BODY = 2_000_000;

	private static final int MAX_VALUE = 1_000_000;

	private final String ns;

	private final Function<String, String> secrets;

	private final JdbcClient jdbc;

	private final BiFunction<String, String, String> tools;

	private final Asker asker;

	private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

	private final boolean inert;

	/** Asks a model: (prompt, model or "", system or "") to the answer. */
	@FunctionalInterface
	public interface Asker {

		String ask(String prompt, String model, String system);

	}

	public ScriptHost(String ns, Function<String, String> secrets, JdbcClient jdbc, BiFunction<String, String, String> tools,
			Asker asker) {
		this(ns, secrets, jdbc, tools, asker, false);
	}

	private ScriptHost(String ns, Function<String, String> secrets, JdbcClient jdbc, BiFunction<String, String, String> tools,
			Asker asker, boolean inert) {
		this.ns = ns;
		this.secrets = secrets;
		this.jdbc = jdbc;
		this.tools = tools;
		this.asker = asker;
		this.inert = inert;
	}

	/** For loading a file to read what it declares: any call to the outside is an error. */
	static ScriptHost inert() {
		return new ScriptHost("", n -> null, null, (a, b) -> "", (a, b, c) -> "", true);
	}

	List<String> logs() {
		return this.logs;
	}

	private void outside(String what) {
		if (this.inert) {
			throw new IllegalStateException(what + " runs only inside run(): the file itself must only declare tools");
		}
	}

	@HostAccess.Export
	public String http(String method, String url, String headersJson, String body, int timeoutMs) {
		outside("http");
		URI uri = URI.create(url);
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			throw new IllegalArgumentException("Only http:// and https:// addresses: " + url);
		}
		if ("169.254.169.254".equals(uri.getHost()) || "metadata.google.internal".equals(uri.getHost())) {
			throw new IllegalArgumentException("Cloud metadata addresses are blocked");
		}
		Map<String, String> headers = JSON.readValue(headersJson == null ? "{}" : headersJson, new TypeReference<>() {
		});
		try {
			HttpRequest.Builder request = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofMillis(Math.max(1000, Math.min(timeoutMs, 120_000))))
				.header("User-Agent", "Forja/0.1 (tool script)")
				.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
			headers.forEach(request::header);
			HttpResponse<String> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
			String text = response.body() == null ? "" : response.body();
			if (text.length() > MAX_BODY) {
				text = text.substring(0, MAX_BODY);
			}
			Map<String, String> out = new LinkedHashMap<>();
			response.headers().map().forEach((k, v) -> out.put(k, String.join(", ", v)));
			log("http", method + " " + url + " → " + response.statusCode() + " (" + text.length() + " chars)");
			return JSON.writeValueAsString(Map.of("status", response.statusCode(), "headers", out, "body", text));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted calling " + url);
		}
		catch (java.io.IOException ex) {
			throw new IllegalStateException("Calling " + url + " failed: " + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()));
		}
	}

	@HostAccess.Export
	public String secret(String name) {
		outside("secret");
		return this.secrets.apply(name);
	}

	@HostAccess.Export
	public String kvGet(String key) {
		outside("store");
		return this.jdbc.sql("SELECT value FROM forja_kv WHERE ns = ? AND key = ?")
			.params(this.ns, key)
			.query(String.class)
			.optional()
			.orElse(null);
	}

	@HostAccess.Export
	public void kvSet(String key, String json) {
		outside("store");
		if (json.length() > MAX_VALUE) {
			throw new IllegalArgumentException("store.set: a value can be at most 1 MB");
		}
		this.jdbc.sql("INSERT INTO forja_kv(ns, key, value, updated_at) VALUES (?, ?, ?, ?) "
				+ "ON CONFLICT(ns, key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at")
			.params(this.ns, key, json, System.currentTimeMillis())
			.update();
	}

	@HostAccess.Export
	public void kvDelete(String key) {
		outside("store");
		this.jdbc.sql("DELETE FROM forja_kv WHERE ns = ? AND key = ?").params(this.ns, key).update();
	}

	@HostAccess.Export
	public String kvList(String prefix) {
		outside("store");
		List<String> keys = this.jdbc.sql("SELECT key FROM forja_kv WHERE ns = ? AND key LIKE ? ESCAPE '\\' ORDER BY key")
			.params(this.ns, prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
			.query(String.class)
			.list();
		return JSON.writeValueAsString(keys);
	}

	@HostAccess.Export
	public String callTool(String name, String argsJson) {
		outside("tools.call");
		log("tool", name + " " + argsJson);
		return this.tools.apply(name, argsJson);
	}

	@HostAccess.Export
	public String ask(String prompt, String model, String system) {
		outside("ask");
		long t = System.currentTimeMillis();
		String answer = this.asker.ask(prompt, model, system);
		log("ask", (model.isBlank() ? "local model" : model) + " answered in " + (System.currentTimeMillis() - t) + " ms");
		return answer;
	}

	@HostAccess.Export
	public void log(String level, String text) {
		if (this.logs.size() < 200) {
			this.logs.add(level + " " + (text.length() > 2000 ? text.substring(0, 2000) + "…" : text));
		}
	}

}
