package dev.forja.run;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * How each agent is doing: how often it fails and why, how long it takes, how often Forja had to
 * step in (asked again, ran its code, climbed the model ladder) and what it cost. Also written in
 * the Prometheus text format, for whoever scrapes metrics.
 */
public final class Health {

	private Health() {
	}

	/**
	 * @param failRate share of runs that did not complete
	 * @param repairsPerRun how often Forja stepped in, per run
	 * @param topErrors the most frequent errors, with how many times each happened
	 * @param bySource runs per source (studio, openai-api, trigger:name...)
	 */
	public record AgentHealth(String agent, int runs, int failed, double failRate, long p50Ms, long p95Ms,
			double repairsPerRun, double toolErrorRate, double spentUsd, List<Map<String, Object>> topErrors,
			Map<String, Integer> bySource, String verdict) {
	}

	public static List<AgentHealth> of(List<RunStore.RunRecord> runs, Map<String, Double> spend) {
		Map<String, List<RunStore.RunRecord>> byAgent = new TreeMap<>();
		runs.forEach(r -> byAgent.computeIfAbsent(r.agent(), k -> new ArrayList<>()).add(r));
		spend.keySet().forEach(a -> byAgent.computeIfAbsent(a, k -> new ArrayList<>()));
		List<AgentHealth> out = new ArrayList<>();
		byAgent.forEach((agent, list) -> out.add(one(agent, list, spend.getOrDefault(agent, 0.0))));
		out.sort(Comparator.comparingDouble(AgentHealth::failRate).reversed().thenComparing(AgentHealth::agent));
		return out;
	}

	private static AgentHealth one(String agent, List<RunStore.RunRecord> runs, double spent) {
		int n = runs.size();
		int failed = (int) runs.stream().filter(r -> !"completed".equals(r.status())).count();
		List<Long> durations = runs.stream().map(RunStore.RunRecord::durationMs).sorted().toList();
		int repairs = runs.stream().mapToInt(RunStore.RunRecord::repairs).sum();
		int toolCalls = runs.stream().mapToInt(RunStore.RunRecord::toolCalls).sum();
		int toolErrors = runs.stream().mapToInt(RunStore.RunRecord::toolErrors).sum();
		Map<String, Long> errors = runs.stream()
			.filter(r -> r.error() != null && !r.error().isBlank())
			.collect(Collectors.groupingBy(r -> shortError(r.error()), Collectors.counting()));
		List<Map<String, Object>> top = errors.entrySet()
			.stream()
			.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
			.limit(3)
			.map(e -> Map.<String, Object>of("error", e.getKey(), "count", e.getValue()))
			.toList();
		Map<String, Integer> bySource = new TreeMap<>();
		runs.forEach(r -> bySource.merge(r.source() == null ? "?" : r.source(), 1, Integer::sum));
		double failRate = n == 0 ? 0 : (double) failed / n;
		double repairsPerRun = n == 0 ? 0 : (double) repairs / n;
		return new AgentHealth(agent, n, failed, round(failRate), percentile(durations, 50), percentile(durations, 95),
				round(repairsPerRun), toolCalls == 0 ? 0 : round((double) toolErrors / toolCalls), round(spent), top,
				bySource, verdict(n, failRate, repairsPerRun));
	}

	/** One plain hint about what to do, from the numbers. */
	static String verdict(int runs, double failRate, double repairsPerRun) {
		if (runs < 3) {
			return "few runs";
		}
		if (failRate >= 0.3) {
			return "fails often: try a bigger model or a fallback, and check its instructions";
		}
		if (repairsPerRun >= 1) {
			return "Forja steps in on most runs: the model struggles, a fallback or clearer steps help";
		}
		if (failRate > 0.1) {
			return "fails now and then: look at the top errors";
		}
		return "healthy";
	}

	static String shortError(String error) {
		String first = error.lines().findFirst().orElse(error).strip();
		return first.length() > 90 ? first.substring(0, 90) + "…" : first;
	}

	/** The numbers in the Prometheus text format (one gauge family per metric, labelled by agent). */
	public static String prometheus(List<AgentHealth> health) {
		StringBuilder out = new StringBuilder();
		Map<String, String> help = new LinkedHashMap<>();
		help.put("forja_agent_runs", "Runs in the window");
		help.put("forja_agent_failed_runs", "Runs that did not complete in the window");
		help.put("forja_agent_duration_p50_seconds", "Median run duration");
		help.put("forja_agent_duration_p95_seconds", "95th percentile run duration");
		help.put("forja_agent_repairs_per_run", "How often Forja stepped in, per run");
		help.put("forja_agent_spent_usd", "Spent on paid models this month");
		for (Map.Entry<String, String> m : help.entrySet()) {
			out.append("# HELP ").append(m.getKey()).append(' ').append(m.getValue()).append('\n');
			out.append("# TYPE ").append(m.getKey()).append(" gauge\n");
			for (AgentHealth h : health) {
				double v = switch (m.getKey()) {
					case "forja_agent_runs" -> h.runs();
					case "forja_agent_failed_runs" -> h.failed();
					case "forja_agent_duration_p50_seconds" -> h.p50Ms() / 1000.0;
					case "forja_agent_duration_p95_seconds" -> h.p95Ms() / 1000.0;
					case "forja_agent_repairs_per_run" -> h.repairsPerRun();
					default -> h.spentUsd();
				};
				out.append(m.getKey()).append("{agent=\"").append(h.agent().replace("\"", "")).append("\"} ")
					.append(String.format(Locale.ROOT, "%s", v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v)))
					.append('\n');
			}
		}
		return out.toString();
	}

	private static long percentile(List<Long> sorted, int p) {
		if (sorted.isEmpty()) {
			return 0;
		}
		int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
		return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
	}

	private static double round(double v) {
		return Math.round(v * 1000) / 1000.0;
	}

}
