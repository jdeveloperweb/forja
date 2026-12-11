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
import dev.forja.run.ForjaEvent;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;

/**
 * What the workbench needs to be useful on its own: real conversations that went wrong offered as
 * Crivo cases.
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

	public BenchApi(AgentSpecStore agents, RunStore runs, Crivo crivo, ForjaDatabase db) {
		this.agents = agents;
		this.runs = runs;
		this.crivo = crivo;
		this.jdbc = db.jdbc();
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
