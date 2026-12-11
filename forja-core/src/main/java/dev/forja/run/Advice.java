package dev.forja.run;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonInclude;

import dev.forja.spec.AgentSpec;

/**
 * What needs a look, each with the fix one click away: a model that is not installed or does not
 * call tools, a model the Crivo says does the job, an agent that fails, one with no cases, a
 * budget almost spent, a live version the Crivo never saw, a trigger that keeps failing. Read from
 * facts the Studio already has; the Studio only draws the list and does what the action says.
 */
public final class Advice {

	/** A live version below this share of the Crivo gets a warning, as publishing does. */
	static final int PASS = 80;

	private Advice() {
	}

	/**
	 * One thing to fix.
	 *
	 * @param kind model-missing, model-pulling, no-tools, crivo-model, failing, struggling,
	 * no-cases, budget, unchecked, trigger-failing
	 * @param severity bad, warn or info
	 * @param actions the fixes, the main one first
	 */
	public record Item(String agent, String kind, String severity, String text, List<Action> actions) {
	}

	/**
	 * A fix: a call to make ({@code method} + {@code url} + {@code body}, asked first with
	 * {@code confirm}), a page to open ({@code href}), or a run to show ({@code run}).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Action(String label, String method, String url, Map<String, Object> body, String confirm, String href,
			String run) {

		static Action call(String label, String url, Map<String, Object> body, String confirm) {
			return new Action(label, "POST", url, body, confirm, null, null);
		}

		static Action open(String label, String href) {
			return new Action(label, null, null, null, null, href, null);
		}

		static Action showRun(String label, String runId) {
			return new Action(label, null, null, null, null, null, runId);
		}

	}

	/**
	 * @param health the last days' numbers, null when it never ran
	 * @param lastFailedRun the id of its latest failed run, if any
	 * @param cases how many Crivo cases it has
	 * @param suggestions how many cases its real conversations suggest
	 * @param recommended the model the Crivo recommends, if any, with its pass rate
	 * @param published the version that answers in production, if any
	 * @param crivoPassRate the share of cases its own model passed on its latest Crivo run; null when it never ran
	 * @param completedRuns how many of its runs (outside the Crivo) finished well, ever
	 */
	public record AgentFacts(AgentSpec spec, Health.AgentHealth health, String lastFailedRun, int cases, int suggestions,
			String recommended, Integer recommendedPassRate, Integer published, Integer crivoPassRate, double spent,
			int completedRuns) {
	}

	/** @param failedInARow how many of its latest runs failed, counting back from the newest */
	public record TriggerFacts(String name, String target, boolean enabled, int failedInARow, String lastError,
			String lastRun) {
	}

	/**
	 * @param ollamaUp whether Ollama answers: without it no model looks installed, so no model advice
	 * @param models every model that can be used (installed and paid), with what it can do
	 * @param pulling models being downloaded right now
	 */
	public record Facts(boolean ollamaUp, Map<String, Set<String>> models, Set<String> pulling, List<AgentFacts> agents,
			List<TriggerFacts> triggers) {
	}

	public static List<Item> of(Facts facts) {
		List<Item> out = new ArrayList<>();
		Map<String, Integer> popularity = new HashMap<>();
		facts.agents().forEach(a -> popularity.merge(a.spec().models() == null ? "" : String.valueOf(a.spec().models().chat()), 1, Integer::sum));
		for (AgentFacts a : facts.agents()) {
			agent(a, facts, popularity, out);
		}
		for (TriggerFacts t : facts.triggers()) {
			if (t.enabled() && t.failedInARow() >= 2) {
				List<Action> actions = new ArrayList<>();
				if (t.lastRun() != null) {
					actions.add(Action.showRun("See the error", t.lastRun()));
				}
				actions.add(Action.call("Pause", "/forja/api/triggers/" + enc(t.name()) + "/enabled", Map.of("enabled", false),
						"Pause the trigger " + t.name() + "?"));
				out.add(new Item(t.target(), "trigger-failing", "bad",
						"The trigger " + t.name() + " failed " + t.failedInARow() + " times in a row", actions));
			}
		}
		out.sort(Comparator.comparingInt(i -> List.of("bad", "warn", "info").indexOf(i.severity())));
		return out;
	}

	private static void agent(AgentFacts a, Facts facts, Map<String, Integer> popularity, List<Item> out) {
		AgentSpec spec = a.spec();
		String name = spec.name();
		String model = spec.models() == null ? null : spec.models().chat();
		boolean needsTools = !spec.tools().isEmpty() || !spec.mcp().isEmpty() || !spec.team().isEmpty()
				|| !spec.knowledge().isEmpty() || !spec.options().mustUse().isEmpty();
		String reco = a.recommended() != null && facts.models().containsKey(a.recommended()) ? a.recommended() : null;
		boolean switchOffered = false;

		if (facts.ollamaUp() && model != null && !model.isBlank()) {
			Set<String> caps = facts.models().get(model);
			if (caps == null) {
				if (facts.pulling().contains(model)) {
					out.add(new Item(name, "model-pulling", "info", model + " is downloading", List.of()));
				}
				else {
					List<Action> actions = new ArrayList<>();
					actions.add(Action.call("Download " + model, "/forja/api/models/pull", Map.of("model", model),
							"Download " + model + "? It can take a few minutes."));
					String alt = alternative(model, reco, needsTools, facts.models(), popularity);
					if (alt != null) {
						actions.add(switchTo(name, model, alt));
					}
					out.add(new Item(name, "model-missing", "bad", model + " is not installed: " + name + " cannot answer",
							actions));
					switchOffered = true;
				}
			}
			else if (needsTools && !caps.contains("tools")) {
				String alt = alternative(model, reco, true, facts.models(), popularity);
				out.add(new Item(name, "no-tools", "bad", model + " does not call tools: the tools of " + name + " are never used",
						alt == null ? List.of(Action.open("See the models", "#/models")) : List.of(switchTo(name, model, alt))));
				switchOffered = true;
			}
		}

		if (!switchOffered && reco != null && !reco.equals(model)) {
			out.add(new Item(name, "crivo-model", "info",
					"The Crivo passes " + name + " on " + reco + " (" + a.recommendedPassRate() + "% of the cases)",
					List.of(switchTo(name, model, reco))));
		}

		Health.AgentHealth h = a.health();
		if (h != null && h.runs() >= 3) {
			List<Action> actions = new ArrayList<>();
			if (a.lastFailedRun() != null) {
				actions.add(Action.showRun("See the last error", a.lastFailedRun()));
			}
			if (a.suggestions() > 0) {
				actions.add(Action.open("Turn them into tests", "#/crivo/" + enc(name) + "?suggest=1"));
			}
			if (h.failRate() >= 0.1 && h.failed() > 0) {
				out.add(new Item(name, "failing", h.failRate() >= 0.3 ? "bad" : "warn",
						name + " failed " + h.failed() + " of " + h.runs() + " runs in 7 days", actions));
			}
			else if (h.repairsPerRun() >= 1) {
				actions.add(Action.open("Compare models", "#/crivo/" + enc(name)));
				out.add(new Item(name, "struggling", "warn", "Forja steps in on most runs of " + name, actions));
			}
		}

		if (a.cases() == 0 && a.completedRuns() > 0) {
			List<Action> actions = new ArrayList<>();
			actions.add(Action.call("Create cases from the last conversations", "/forja/api/crivo/" + enc(name) + "/cases/from-runs",
					Map.of("limit", 3), "Create up to 3 cases from the last conversations of " + name + "?"));
			if (a.suggestions() > 0) {
				actions.add(Action.open("Review " + a.suggestions() + " suggestions", "#/crivo/" + enc(name) + "?suggest=1"));
			}
			out.add(new Item(name, "no-cases", "warn", name + " has no Crivo cases: a change can break it unnoticed", actions));
		}

		Double budget = spec.options().monthlyBudgetUsd();
		if (budget != null && budget > 0 && a.spent() >= budget * 0.8) {
			double raised = Math.ceil(budget * 2);
			out.add(new Item(name, "budget", a.spent() >= budget ? "bad" : "warn",
					name + " spent US$ " + money(a.spent()) + " of its US$ " + money(budget) + " monthly limit",
					List.of(Action.open("Adjust the limit", "#/agent/" + enc(name) + "?focus=budget"),
							Action.call("Raise to US$ " + money(raised), "/forja/api/agents/" + enc(name) + "/budget",
									Map.of("monthlyBudgetUsd", raised),
									"Raise the monthly limit of " + name + " to US$ " + money(raised) + "?"))));
		}

		if (a.published() != null && a.cases() > 0 && (a.crivoPassRate() == null || a.crivoPassRate() < PASS)) {
			out.add(new Item(name, "unchecked", "warn",
					a.crivoPassRate() == null ? "v" + a.published() + " of " + name + " is live and never went through the Crivo"
							: "v" + a.published() + " of " + name + " is live and passes " + a.crivoPassRate() + "% of the Crivo",
					List.of(Action.open("Run the Crivo", "#/crivo/" + enc(name) + "?run=1"))));
		}
	}

	/**
	 * The model to offer instead: the Crivo's pick when it fits, else the one most agents here
	 * already use (it is known to work and stays warm), else the first that fits.
	 */
	static String alternative(String current, String reco, boolean needsTools, Map<String, Set<String>> models,
			Map<String, Integer> popularity) {
		if (reco != null && !reco.equals(current) && (!needsTools || models.getOrDefault(reco, Set.of()).contains("tools"))) {
			return reco;
		}
		return models.entrySet()
			.stream()
			.filter(e -> !e.getKey().equals(current) && !e.getKey().contains("embed")
					&& (needsTools ? e.getValue().contains("tools") : e.getValue().contains("completion")))
			.max(Comparator.comparingInt((Map.Entry<String, Set<String>> e) -> popularity.getOrDefault(e.getKey(), 0)))
			.map(Map.Entry::getKey)
			.orElse(null);
	}

	private static Action switchTo(String agent, String from, String to) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("model", to);
		return Action.call("Switch to " + to, "/forja/api/agents/" + enc(agent) + "/model", body,
				"Switch " + agent + " from " + from + " to " + to + "?");
	}

	private static String money(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}

}
