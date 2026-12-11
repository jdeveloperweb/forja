package dev.forja.studio;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.config.ForjaDatabase;
import dev.forja.crivo.CaseSuggestions;
import dev.forja.crivo.Crivo;
import dev.forja.crivo.CrivoSpec;
import dev.forja.model.OllamaModels;
import dev.forja.run.Advice;
import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.run.Health;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;
import dev.forja.spec.AgentVersions;
import dev.forja.spec.Languages;
import dev.forja.trigger.Triggers;

/**
 * What the workbench needs to be useful on its own: real conversations that went wrong offered as
 * Crivo cases, and what needs a look with the fix one click away (and the calls those fixes make).
 */
@RestController
public class BenchApi {

	/** How far back the suggestions look, per agent. */
	static final int SUGGESTION_RUNS = 150;

	private static final String DISMISSED = "crivo-dismissed";

	private final AgentSpecStore agents;

	private final RunStore runs;

	private final Crivo crivo;

	private final JdbcClient jdbc;

	/** Suggestions per agent, read again when its runs, its cases or what was dismissed change. */
	private final Map<String, Cached> suggestions = new ConcurrentHashMap<>();

	private final OllamaModels models;

	private final AgentVersions versions;

	private final Triggers triggers;

	private final AgentRunner runner;

	/** Models being downloaded by a "Download" fix. */
	private final Set<String> pulling = ConcurrentHashMap.newKeySet();

	private volatile List<Advice.Item> advice;

	private volatile Map<String, Object> count;

	private volatile long countAt;

	private volatile long adviceAt;

	public BenchApi(AgentSpecStore agents, RunStore runs, Crivo crivo, ForjaDatabase db, OllamaModels models,
			AgentVersions versions, Triggers triggers, AgentRunner runner) {
		this.agents = agents;
		this.runs = runs;
		this.crivo = crivo;
		this.jdbc = db.jdbc();
		this.models = models;
		this.versions = versions;
		this.triggers = triggers;
		this.runner = runner;
	}

	// ---- the first success: an agent, a question that worked, its first Crivo case ----

	private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

	/**
	 * The short path a new Studio shows on the workbench. {@code state}: active (with each step
	 * read from the real data), ready (all three done, shown once), skip (the Studio already had
	 * runs when it was first opened), dismissed or done.
	 */
	@GetMapping("/forja/api/onboarding")
	public Map<String, Object> onboarding() {
		Map<String, Object> stored = readOnboarding();
		if (stored == null) {
			boolean used = this.runs.list(null, null, 50).stream().anyMatch(r -> !"crivo".equals(r.source()));
			stored = new LinkedHashMap<>();
			stored.put("state", used ? "skip" : "active");
			stored.put("startedAt", System.currentTimeMillis());
			writeOnboarding(stored);
		}
		Map<String, Object> out = new LinkedHashMap<>();
		String state = String.valueOf(stored.get("state"));
		out.put("state", state);
		if (!"active".equals(state)) {
			return out;
		}
		long since = stored.get("startedAt") instanceof Number n ? n.longValue() : 0;
		List<RunStore.RunRecord> mine = this.runs.since(since)
			.stream()
			.filter(r -> !"crivo".equals(r.source()))
			.toList();
		String agent = stored.get("agent") == null ? null : String.valueOf(stored.get("agent"));
		if (agent == null && !mine.isEmpty()) {
			agent = mine.get(mine.size() - 1).agent();
		}
		if (agent == null) {
			// an agent made after the Studio was first opened counts as picked
			for (AgentSpec a : this.agents.list()) {
				List<AgentVersions.Version> vs = this.versions.list(a.name());
				if (!vs.isEmpty() && vs.stream().allMatch(v -> v.savedAt() >= since)) {
					agent = a.name();
				}
			}
		}
		String chosen = agent;
		RunStore.RunRecord ok = null;
		for (int i = mine.size() - 1; i >= 0; i--) {
			RunStore.RunRecord r = mine.get(i);
			if ("completed".equals(r.status()) && (ok == null || (chosen != null && chosen.equals(r.agent()) && !chosen.equals(ok.agent())))) {
				ok = r;
			}
		}
		boolean tested = false;
		Map<String, Set<String>> cases = new java.util.HashMap<>();
		for (RunStore.RunRecord r : mine) {
			if ("completed".equals(r.status()) && r.input() != null && cases
				.computeIfAbsent(r.agent(), a -> {
					Set<String> ids = new HashSet<>();
					try {
						this.crivo.spec(a).cases().forEach(c -> ids.add(CaseSuggestions.id(c.input())));
					}
					catch (RuntimeException ex) {
						// unreadable file: no case
					}
					return ids;
				})
				.contains(CaseSuggestions.id(r.input()))) {
				tested = true;
			}
		}
		Map<String, Object> steps = new LinkedHashMap<>();
		steps.put("pick", agent != null);
		steps.put("run", ok != null);
		steps.put("test", tested);
		out.put("steps", steps);
		out.put("agent", agent);
		if (ok != null) {
			Map<String, Object> run = new LinkedHashMap<>();
			run.put("id", ok.id());
			run.put("agent", ok.agent());
			run.put("input", ok.input());
			try {
				run.put("tools", toolsThatWorked(this.runs.get(ok.id()).trace()));
			}
			catch (RuntimeException ex) {
				run.put("tools", List.of());
			}
			out.put("run", run);
		}
		if (agent != null && ok != null && tested) {
			out.put("state", "ready");
		}
		return out;
	}

	/** Body: {@code state} (dismissed, done, active) and/or {@code agent} (the one picked in step 1). */
	@org.springframework.web.bind.annotation.PutMapping("/forja/api/onboarding")
	public Map<String, Object> saveOnboarding(@RequestBody Map<String, Object> body) {
		Map<String, Object> stored = readOnboarding();
		if (stored == null) {
			stored = new LinkedHashMap<>();
			stored.put("startedAt", System.currentTimeMillis());
		}
		Object state = body.get("state");
		if (state != null) {
			if (!List.of("active", "dismissed", "done").contains(String.valueOf(state))) {
				throw new IllegalArgumentException("state is active, dismissed or done");
			}
			stored.put("state", String.valueOf(state));
			if ("active".equals(state)) {
				stored.put("startedAt", System.currentTimeMillis());
				stored.remove("agent");
			}
		}
		if (body.get("agent") != null) {
			String agent = String.valueOf(body.get("agent"));
			this.agents.get(agent);
			stored.put("agent", agent);
		}
		stored.putIfAbsent("state", "active");
		writeOnboarding(stored);
		return onboarding();
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> readOnboarding() {
		return this.jdbc.sql("SELECT value FROM forja_kv WHERE ns = 'studio' AND key = 'onboarding'")
			.query(String.class)
			.optional()
			.map(v -> {
				try {
					return (Map<String, Object>) new LinkedHashMap<String, Object>(JSON.readValue(v, Map.class));
				}
				catch (RuntimeException ex) {
					return null;
				}
			})
			.orElse(null);
	}

	private void writeOnboarding(Map<String, Object> value) {
		this.jdbc.sql("INSERT OR REPLACE INTO forja_kv(ns, key, value, updated_at) VALUES ('studio', 'onboarding', ?, ?)")
			.params(JSON.writeValueAsString(value), System.currentTimeMillis())
			.update();
	}

	// ---- what needs a look, with its fix ----

	/** The workbench reads it every few seconds: the list is made again at most every 10 s, or after a fix. */
	@GetMapping("/forja/api/advice")
	public List<Advice.Item> advice() {
		List<Advice.Item> cached = this.advice;
		if (cached != null && System.currentTimeMillis() - this.adviceAt < 10_000) {
			return cached;
		}
		List<Advice.Item> fresh = Advice.of(facts());
		this.advice = fresh;
		this.adviceAt = System.currentTimeMillis();
		return fresh;
	}

	Advice.Facts facts() {
		boolean up = this.models.reachable();
		Map<String, Set<String>> installed = new LinkedHashMap<>();
		this.models.list().forEach(m -> installed.put(m.name(), m.capabilities() == null ? Set.of() : m.capabilities()));
		long since = System.currentTimeMillis() - java.time.Duration.ofDays(7).toMillis();
		List<RunStore.RunRecord> week = this.runs.since(since);
		Map<String, Double> spend = this.runs.spendByAgent(this.runner.monthStart());
		Map<String, Health.AgentHealth> health = new LinkedHashMap<>();
		Health.of(week, spend).forEach(x -> health.put(x.agent(), x));
		List<Advice.AgentFacts> agentFacts = new ArrayList<>();
		for (AgentSpec spec : this.agents.list()) {
			String name = spec.name();
			String lastFailed = null;
			for (int i = week.size() - 1; i >= 0; i--) {
				RunStore.RunRecord r = week.get(i);
				if (name.equals(r.agent()) && "failed".equals(r.status()) && !"crivo".equals(r.source())) {
					lastFailed = r.id();
					break;
				}
			}
			int cases;
			try {
				cases = this.crivo.spec(name).cases().size();
			}
			catch (RuntimeException ex) {
				cases = 0;
			}
			var reco = this.crivo.recommend(name).orElse(null);
			Integer passRate = null;
			String chat = spec.models() == null ? null : spec.models().chat();
			for (Map<String, Object> row : this.crivo.leaderboard(name)) {
				int n = ((Number) row.get("cases")).intValue();
				if (n > 0 && String.valueOf(row.get("model")).equals(chat)) {
					passRate = (int) Math.round(((Number) row.get("passed")).doubleValue() * 100 / n);
				}
			}
			int completed = (int) this.runs.list(name, null, 200)
				.stream()
				.filter(r -> "completed".equals(r.status()) && !"crivo".equals(r.source()))
				.count();
			agentFacts.add(new Advice.AgentFacts(spec, health.get(name), lastFailed, cases, suggestionsOf(spec).size(),
					reco == null ? null : String.valueOf(reco.get("model")),
					reco == null ? null : ((Number) reco.get("passRate")).intValue(),
					this.versions.published(name).map(AgentVersions.Version::version).orElse(null), passRate,
					spend.getOrDefault(name, 0.0), completed));
		}
		List<Advice.TriggerFacts> triggerFacts = new ArrayList<>();
		for (Triggers.Trigger t : this.triggers.list()) {
			List<RunStore.RunRecord> fired = this.runs.list(null, "trigger:" + t.name(), 10);
			int inARow = 0;
			while (inARow < fired.size() && !"completed".equals(fired.get(inARow).status())) {
				inARow++;
			}
			triggerFacts.add(new Advice.TriggerFacts(t.name(), t.flow() != null && !t.flow().isBlank() ? t.flow() : t.agent(),
					t.enabled(), inARow, fired.isEmpty() ? null : fired.get(0).error(), fired.isEmpty() ? null : fired.get(0).id()));
		}
		return new Advice.Facts(up, installed, Set.copyOf(this.pulling), agentFacts, triggerFacts);
	}

	/** Puts another model in the agent's brain (a new version of the agent, as any save). Body: {@code model}. */
	@PostMapping("/forja/api/agents/{name}/model")
	public Map<String, Object> switchModel(@PathVariable String name, @RequestBody Map<String, Object> body) {
		String model = body == null || body.get("model") == null ? "" : String.valueOf(body.get("model")).strip();
		if (model.isEmpty()) {
			throw new IllegalArgumentException("Which model?");
		}
		if (this.models.reachable() && this.models.list().stream().noneMatch(m -> m.name().equals(model))) {
			throw new IllegalArgumentException(model + " is not installed");
		}
		AgentSpec s = this.agents.get(name);
		AgentSpec.Models m = s.models();
		AgentSpec.Models next = new AgentSpec.Models(model, m == null ? null : m.router(), m == null ? null : m.reasoning(),
				m == null ? null : m.vision(), m == null ? null : m.embedding(),
				m == null ? List.of() : m.fallback().stream().filter(f -> !f.equals(model)).toList());
		this.agents.save(new AgentSpec(s.name(), s.description(), next, s.instructions(), s.language(), s.tools(), s.confirm(),
				s.memory(), s.mcp(), s.knowledge(), s.team(), s.options()));
		this.advice = null;
		return Map.of("agent", name, "model", model);
	}

	/** Changes the agent's monthly limit on paid models. Body: {@code monthlyBudgetUsd} (null: no limit). */
	@PostMapping("/forja/api/agents/{name}/budget")
	public Map<String, Object> budget(@PathVariable String name, @RequestBody Map<String, Object> body) {
		Object value = body == null ? null : body.get("monthlyBudgetUsd");
		Double budget = value == null ? null : ((Number) value).doubleValue();
		AgentSpec s = this.agents.get(name);
		AgentSpec.Options o = s.options();
		this.agents.save(new AgentSpec(s.name(), s.description(), s.models(), s.instructions(), s.language(), s.tools(),
				s.confirm(), s.memory(), s.mcp(), s.knowledge(), s.team(), new AgentSpec.Options(o.temperature(),
						o.contextWindow(), o.maxSteps(), o.mustUse(), o.answer(), o.timeoutSeconds(), budget, o.output())));
		this.advice = null;
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("agent", name);
		out.put("monthlyBudgetUsd", budget);
		return out;
	}

	/** Turns a trigger off (or on again). Body: {@code enabled}. */
	@PostMapping("/forja/api/triggers/{name}/enabled")
	public Map<String, Object> enableTrigger(@PathVariable String name, @RequestBody Map<String, Object> body) {
		boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
		Triggers.Trigger t = this.triggers.find(name).orElseThrow(() -> new IllegalArgumentException("No trigger " + name));
		this.triggers.save(new Triggers.Trigger(t.name(), t.description(), t.agent(), t.flow(), t.schedule(), t.text(), enabled,
				t.token()));
		this.advice = null;
		return Map.of("trigger", name, "enabled", enabled);
	}

	/** Asks Ollama to download a model; answers at once, the download goes on in the background. Body: {@code model}. */
	@PostMapping("/forja/api/models/pull")
	public ResponseEntity<Map<String, Object>> pull(@RequestBody Map<String, Object> body) {
		String model = body == null || body.get("model") == null ? "" : String.valueOf(body.get("model")).strip();
		if (!model.matches("[A-Za-z0-9._:/-]{1,120}")) {
			throw new IllegalArgumentException("Not a model name: " + model);
		}
		if (this.models.isRemote(model)) {
			throw new IllegalArgumentException(model + " is a paid model: there is nothing to download");
		}
		if (this.pulling.add(model)) {
			Thread.ofVirtual().name("forja-pull-" + model).start(() -> {
				try {
					java.net.http.HttpClient.newHttpClient()
						.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(this.models.baseUrl() + "/api/pull"))
							.timeout(java.time.Duration.ofHours(3))
							.header("Content-Type", "application/json")
							.POST(java.net.http.HttpRequest.BodyPublishers.ofString(
									"{\"model\":\"" + model + "\",\"stream\":false}"))
							.build(), java.net.http.HttpResponse.BodyHandlers.discarding());
				}
				catch (java.io.IOException ex) {
					// Ollama went away: the warning stays and offers the download again
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				finally {
					this.pulling.remove(model);
					this.advice = null;
				}
			});
		}
		this.advice = null;
		return ResponseEntity.accepted().body(Map.of("model", model, "pulling", true));
	}

	/**
	 * Turns the agent's last finished conversations into cases, as "Make it a test" does in the
	 * Playground: the tools that worked, its language. Body: optional {@code limit} (default 3).
	 */
	@PostMapping("/forja/api/crivo/{agent}/cases/from-runs")
	public Map<String, Object> casesFromRuns(@PathVariable String agent, @RequestBody(required = false) Map<String, Object> body) {
		int limit = body == null || !(body.get("limit") instanceof Number n) ? 3 : Math.max(1, Math.min(n.intValue(), 10));
		AgentSpec spec = this.agents.get(agent);
		Set<String> known = new HashSet<>();
		try {
			this.crivo.spec(agent).cases().forEach(c -> known.add(CaseSuggestions.id(c.input())));
		}
		catch (RuntimeException ex) {
			// a file that does not parse: addCase will say so
		}
		List<String> ids = new ArrayList<>();
		for (RunStore.RunWithTrace rt : this.runs.recentWithTraces(agent, 100)) {
			RunStore.RunRecord r = rt.run();
			if (ids.size() >= limit) {
				break;
			}
			if (!"completed".equals(r.status()) || "crivo".equals(r.source()) || r.input() == null || r.input().isBlank()
					|| !known.add(CaseSuggestions.id(r.input()))) {
				continue;
			}
			ids.add(this.crivo.addCase(agent, r.input(), toolsThatWorked(rt.trace()), !spec.options().mustUse().isEmpty(),
					Languages.detect(r.input())));
		}
		if (ids.isEmpty()) {
			throw new IllegalArgumentException(agent + " has no finished conversation that is not a case yet");
		}
		this.advice = null;
		this.count = null;
		return Map.of("ids", ids);
	}

	// ---- suggestions: real runs that went wrong become Crivo cases ----

	@GetMapping("/forja/api/crivo/{agent}/suggestions")
	public Map<String, Object> suggestions(@PathVariable String agent) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("agent", agent);
		out.put("suggestions", suggestionsOf(agent));
		return out;
	}

	/** How many suggestions each agent has, for the workbench. */
	@GetMapping("/forja/api/crivo-suggestions")
	public Map<String, Object> suggestionCount() {
		Map<String, Object> cached = this.count;
		if (cached != null && System.currentTimeMillis() - this.countAt < 10_000) {
			return cached;
		}
		Map<String, Integer> byAgent = new LinkedHashMap<>();
		int total = 0;
		for (AgentSpec a : this.agents.list()) {
			int n = suggestionsOf(a).size();
			if (n > 0) {
				byAgent.put(a.name(), n);
				total += n;
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("total", total);
		out.put("agents", byAgent);
		this.count = out;
		this.countAt = System.currentTimeMillis();
		return out;
	}

	/**
	 * Writes the suggestion as a case. Body (optional): the {@code input} and {@code expect} as the
	 * person edited them; without it, the suggestion as it came.
	 */
	@PostMapping("/forja/api/crivo/{agent}/suggestions/{id}/accept")
	public Map<String, Object> accept(@PathVariable String agent, @PathVariable String id,
			@RequestBody(required = false) CaseEdit edit) {
		CaseSuggestions.Suggestion s = suggestionsOf(agent).stream()
			.filter(x -> x.id().equals(id))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("No suggestion " + id + ": it was already taken or dismissed"));
		String input = edit != null && edit.input() != null && !edit.input().isBlank() ? edit.input() : s.input();
		CrivoSpec.Expect expect = edit != null && edit.expect() != null ? edit.expect() : s.expect();
		String caseId = this.crivo.addCase(agent, input, expect, "from a real run (" + s.reason() + "): " + s.runId());
		// edited into another question, the original would come back: it is settled either way
		dismiss(agent, id);
		return Map.of("id", caseId);
	}

	@PostMapping("/forja/api/crivo/{agent}/suggestions/{id}/dismiss")
	public Map<String, Object> dismissSuggestion(@PathVariable String agent, @PathVariable String id) {
		dismiss(agent, id);
		return Map.of("dismissed", id);
	}

	public record CaseEdit(String input, CrivoSpec.Expect expect) {
	}

	List<CaseSuggestions.Suggestion> suggestionsOf(String agent) {
		return this.agents.find(agent).map(this::suggestionsOf).orElse(List.of());
	}

	List<CaseSuggestions.Suggestion> suggestionsOf(AgentSpec spec) {
		String agent = spec.name();
		List<RunStore.RunRecord> latest = this.runs.list(agent, null, 1);
		Set<String> dismissed = dismissed(agent);
		String crivoText = this.crivo.specText(agent);
		String key = (latest.isEmpty() ? "" : latest.get(0).id()) + "|" + crivoText.hashCode() + "|" + dismissed.size()
				+ "|" + spec.hashCode();
		Cached cached = this.suggestions.get(agent);
		if (cached != null && cached.key().equals(key)) {
			return cached.list();
		}
		List<String> inputs = new ArrayList<>();
		try {
			this.crivo.spec(agent).cases().forEach(c -> inputs.add(c.input()));
		}
		catch (RuntimeException ex) {
			// a case file that does not parse: no case counts as known
		}
		List<CaseSuggestions.Suggestion> list = CaseSuggestions.of(spec, this.runs.recentWithTraces(agent, SUGGESTION_RUNS),
				inputs, dismissed, this.runs.declined());
		this.suggestions.put(agent, new Cached(key, list));
		return list;
	}

	private record Cached(String key, List<CaseSuggestions.Suggestion> list) {
	}

	private Set<String> dismissed(String agent) {
		Set<String> out = new HashSet<>();
		String prefix = agent + "/";
		this.jdbc.sql("SELECT key FROM forja_kv WHERE ns = ?")
			.param(DISMISSED)
			.query(String.class)
			.list()
			.stream()
			.filter(k -> k.startsWith(prefix))
			.forEach(k -> out.add(k.substring(prefix.length())));
		return out;
	}

	private void dismiss(String agent, String id) {
		this.jdbc.sql("INSERT OR REPLACE INTO forja_kv(ns, key, value, updated_at) VALUES (?, ?, '1', ?)")
			.params(DISMISSED, agent + "/" + id, System.currentTimeMillis())
			.update();
		this.suggestions.remove(agent);
		this.advice = null;
		this.count = null;
	}

	/** The tools whose last call worked in a run: what a case made from it expects. */
	static List<String> toolsThatWorked(List<ForjaEvent> trace) {
		Set<String> tools = new LinkedHashSet<>();
		for (ForjaEvent e : trace) {
			if ("tool.completed".equals(e.type()) && e.data() != null && Boolean.TRUE.equals(e.data().get("ok"))
					&& e.data().get("name") != null) {
				tools.add(String.valueOf(e.data().get("name")));
			}
		}
		return List.copyOf(tools);
	}

	@org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(ex.getMessage())));
	}

}
