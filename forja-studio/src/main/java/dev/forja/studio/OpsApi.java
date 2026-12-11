package dev.forja.studio;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.config.ForjaProperties;
import dev.forja.crivo.Crivo;
import dev.forja.flow.FlowStore;
import dev.forja.model.ModelProfiles;
import dev.forja.model.OllamaModels;
import dev.forja.run.AgentRunner;
import dev.forja.run.Health;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpecStore;
import dev.forja.spec.AgentVersions;
import dev.forja.trigger.Triggers;

/**
 * Running agents for real: model profiles, versions and publishing, triggers, health, the Crivo's
 * model recommendation, and bringing agents in from a link or the gallery.
 */
@RestController
public class OpsApi {

	/** Where the community gallery lives; a copy ships inside the Studio for when it cannot be reached. */
	static final String GALLERY_URL = "https://raw.githubusercontent.com/jdeveloperweb/forja/main/gallery/index.json";

	private final ModelProfiles profiles;

	private final OllamaModels models;

	private final AgentVersions versions;

	private final AgentSpecStore agents;

	private final Triggers triggers;

	private final RunStore runs;

	private final AgentRunner runner;

	private final Crivo crivo;

	private final Bundle bundle;

	/** A public demo must not hand out the webhook tokens. */
	private final boolean demo;

	private volatile String galleryCache;

	private volatile long galleryAt;

	public OpsApi(ModelProfiles profiles, OllamaModels models, AgentVersions versions, AgentSpecStore agents,
			Triggers triggers, RunStore runs, AgentRunner runner, Crivo crivo, ForjaProperties props, FlowStore flows,
			dev.forja.tool.http.HttpTools httpTools, dev.forja.tool.script.ScriptTools scripts,
			org.springframework.core.env.Environment env) {
		this.demo = "true".equals(env.getProperty("forja.demo", ""));
		this.profiles = profiles;
		this.models = models;
		this.versions = versions;
		this.agents = agents;
		this.triggers = triggers;
		this.runs = runs;
		this.runner = runner;
		this.crivo = crivo;
		this.bundle = new Bundle(props, agents, flows, crivo, httpTools, scripts);
	}

	// ---- 1. model profiles ----

	@GetMapping("/forja/api/model-profiles")
	public Map<String, ModelProfiles.Profile> profiles() {
		return this.profiles.all();
	}

	@PutMapping("/forja/api/model-profiles/{model}")
	public Map<String, ModelProfiles.Profile> saveProfile(@PathVariable String model, @RequestBody ModelProfiles.Profile profile) {
		this.profiles.save(model, profile);
		return this.profiles.all();
	}

	// ---- 3. the Crivo's recommendation ----

	@GetMapping("/forja/api/crivo/{agent}/recommendation")
	public Map<String, Object> recommendation(@PathVariable String agent) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("agent", agent);
		out.put("current", this.agents.find(agent).map(a -> a.models().chat()).orElse(""));
		out.put("threshold", Math.round(Crivo.RECOMMEND_PASS * 100));
		this.crivo.recommend(agent).ifPresent(r -> out.put("recommended", r));
		return out;
	}

	/** The recommendation of every agent that went through the Crivo, for the agent cards. */
	@GetMapping("/forja/api/crivo/recommendations")
	public Map<String, Object> recommendations() {
		Map<String, Object> out = new LinkedHashMap<>();
		for (var a : this.agents.list()) {
			this.crivo.recommend(a.name()).ifPresent(r -> out.put(a.name(), r));
		}
		return out;
	}

	// ---- 5. limits ----

	@GetMapping("/forja/api/agents/{name}/spend")
	public Map<String, Object> spend(@PathVariable String name) {
		var spec = this.agents.get(name);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("spentThisMonth", this.runner.spentThisMonth(name));
		out.put("monthlyBudgetUsd", spec.options().monthlyBudgetUsd());
		out.put("timeoutSeconds", spec.options().timeoutSeconds());
		return out;
	}

	// ---- 7. versions and publishing ----

	/** The published version of each agent that has one, for the agent cards. */
	@GetMapping("/forja/api/agents-published")
	public Map<String, Integer> published() {
		Map<String, Integer> out = new LinkedHashMap<>();
		for (var a : this.agents.list()) {
			this.versions.published(a.name()).ifPresent(v -> out.put(a.name(), v.version()));
		}
		return out;
	}

	@GetMapping("/forja/api/agents/{name}/versions")
	public List<Map<String, Object>> versions(@PathVariable String name) {
		return this.versions.list(name).stream().map(OpsApi::version).toList();
	}

	@GetMapping("/forja/api/agents/{name}/versions/{version}")
	public Map<String, Object> version(@PathVariable String name, @PathVariable int version) {
		var v = this.versions.get(name, version).orElseThrow(() -> new IllegalArgumentException("No version " + version));
		Map<String, Object> out = version(v);
		out.put("yaml", v.yaml());
		return out;
	}

	/**
	 * Puts a version in production. Body: optional {@code version} (the draft when missing) and
	 * {@code note}. The answer carries the agent's Crivo result, so the Studio can warn when the
	 * version was never put through it.
	 */
	@PostMapping("/forja/api/agents/{name}/publish")
	public Map<String, Object> publish(@PathVariable String name, @RequestBody(required = false) Map<String, Object> body) {
		Integer version = body == null || body.get("version") == null ? null : ((Number) body.get("version")).intValue();
		String note = body == null || body.get("note") == null ? null : String.valueOf(body.get("note"));
		Map<String, Object> out = version(this.versions.publish(name, version, note));
		out.put("crivo", this.crivo.leaderboard(name));
		return out;
	}

	@PostMapping("/forja/api/agents/{name}/unpublish")
	public Map<String, Object> unpublish(@PathVariable String name) {
		this.versions.unpublish(name);
		return Map.of("published", false);
	}

	@PostMapping("/forja/api/agents/{name}/versions/{version}/restore")
	public Map<String, Object> restore(@PathVariable String name, @PathVariable int version) {
		return version(this.versions.restore(name, version));
	}

	private static Map<String, Object> version(AgentVersions.Version v) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("version", v.version());
		out.put("savedAt", v.savedAt());
		out.put("note", v.note() == null ? "" : v.note());
		out.put("published", v.published());
		return out;
	}

	// ---- 8. triggers ----

	@GetMapping("/forja/api/triggers")
	public List<Map<String, Object>> triggers() {
		return this.triggers.list().stream().map(this::trigger).toList();
	}

	@PutMapping("/forja/api/triggers/{name}")
	public Map<String, Object> saveTrigger(@PathVariable String name, @RequestBody Triggers.Trigger trigger) {
		if (!name.equals(trigger.name())) {
			this.triggers.find(name).ifPresent(t -> this.triggers.delete(name));
		}
		return trigger(this.triggers.save(trigger));
	}

	@DeleteMapping("/forja/api/triggers/{name}")
	public void deleteTrigger(@PathVariable String name) {
		this.triggers.delete(name);
	}

	/** Runs a trigger now, from the Studio. */
	@PostMapping("/forja/api/triggers/{name}/run")
	public Map<String, Object> runTrigger(@PathVariable String name, @RequestBody(required = false) String body) {
		var t = this.triggers.find(name).orElseThrow(() -> new IllegalArgumentException("No trigger " + name));
		return Map.of("runId", this.triggers.fire(t, body == null ? "" : body));
	}

	/**
	 * The webhook other systems call: {@code POST /forja/hooks/<name>} with the trigger's token in
	 * {@code ?token=} or the {@code x-forja-token} header. The body goes into {@code {{body}}}.
	 * Answers at once with the run id; the run goes on in the background.
	 */
	@PostMapping("/forja/hooks/{name}")
	public ResponseEntity<Map<String, Object>> hook(@PathVariable String name, @RequestParam(required = false) String token,
			@RequestHeader(name = "x-forja-token", required = false) String headerToken,
			@RequestBody(required = false) String body) {
		var t = this.triggers.find(name).orElse(null);
		String given = token != null ? token : headerToken;
		if (t == null || !t.webhook() || given == null || t.token() == null
				|| !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), t.token().getBytes(StandardCharsets.UTF_8))) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "No such webhook, or a wrong token"));
		}
		if (!t.enabled()) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "This trigger is turned off"));
		}
		return ResponseEntity.accepted().body(Map.of("runId", this.triggers.fire(t, body == null ? "" : body)));
	}

	private Map<String, Object> trigger(Triggers.Trigger t) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("name", t.name());
		out.put("description", t.description() == null ? "" : t.description());
		out.put("agent", t.agent() == null ? "" : t.agent());
		out.put("flow", t.flow() == null ? "" : t.flow());
		out.put("schedule", t.schedule() == null ? "" : t.schedule());
		out.put("text", t.text() == null ? "" : t.text());
		out.put("enabled", t.enabled());
		out.put("webhook", t.webhook());
		if (t.bot()) {
			// which secret holds the bot token, never the token
			out.put("telegram", new Triggers.Telegram(null, t.telegram().secret(), t.telegram().allow(), t.telegram().webhook()));
		}
		out.put("token", this.demo ? "" : t.token());
		this.triggers.next(t).ifPresent(n -> out.put("next", n.toInstant().toEpochMilli()));
		this.triggers.lastFired(t.name()).ifPresent(f -> out.put("last", f));
		out.put("runs", this.runs.list(null, "trigger:" + t.name(), 5));
		return out;
	}

	// ---- 9. health ----

	@GetMapping("/forja/api/health/agents")
	public Map<String, Object> health(@RequestParam(defaultValue = "7") int days) {
		long since = System.currentTimeMillis() - Duration.ofDays(Math.max(1, Math.min(days, 90))).toMillis();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("days", days);
		out.put("agents", Health.of(this.runs.since(since), this.runs.spendByAgent(this.runner.monthStart())));
		return out;
	}

	/** The same numbers for Prometheus (or an OpenTelemetry collector scraping it). */
	@GetMapping(path = "/forja/api/metrics/prometheus", produces = "text/plain; version=0.0.4")
	public String prometheus(@RequestParam(defaultValue = "7") int days) {
		long since = System.currentTimeMillis() - Duration.ofDays(Math.max(1, Math.min(days, 90))).toMillis();
		return Health.prometheus(Health.of(this.runs.since(since), this.runs.spendByAgent(this.runner.monthStart())));
	}

	// ---- 10. sharing: from a link, and the gallery ----

	/** Imports from a link. Body: {@code url}; {@code apply=false} only says what it would do. */
	@PostMapping("/forja/api/bundle/from-url")
	public Map<String, Object> importUrl(@RequestBody Map<String, String> body, @RequestParam(defaultValue = "false") boolean apply) {
		UrlImport.Fetched f = UrlImport.fetch(body.get("url"));
		List<Bundle.Item> items = this.bundle.importZip(f.zip(), apply, f.prefix());
		boolean valid = items.stream().noneMatch(i -> i.error() != null);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("source", f.source());
		out.put("valid", valid);
		out.put("applied", apply && valid);
		out.put("items", items);
		return out;
	}

	/** The community gallery: agents (with their tools and cases) anyone can bring in with one click. */
	@GetMapping(path = "/forja/api/gallery", produces = "application/json")
	public String gallery() {
		if (this.galleryCache != null && System.currentTimeMillis() - this.galleryAt < Duration.ofMinutes(10).toMillis()) {
			return this.galleryCache;
		}
		try {
			HttpResponse<String> res = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
				.send(HttpRequest.newBuilder(URI.create(GALLERY_URL)).timeout(Duration.ofSeconds(8)).GET().build(),
						HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() == 200 && res.body().strip().startsWith("{")) {
				this.galleryCache = res.body();
				this.galleryAt = System.currentTimeMillis();
				return res.body();
			}
		}
		catch (IOException ex) {
			// offline: the copy that ships with the Studio
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		try (InputStream in = OpsApi.class.getResourceAsStream("/META-INF/resources/forja/gallery.json")) {
			return in == null ? "{\"items\":[]}" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			return "{\"items\":[]}";
		}
	}

	@org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(ex.getMessage())));
	}

}
