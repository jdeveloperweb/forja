package dev.forja.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every run, with its numbers and its full trace: the raw material of the metrics screen.
 */
public class RunStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	public RunStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public void save(RunRecord r, List<ForjaEvent> trace) {
		this.jdbc.sql("""
				INSERT OR REPLACE INTO forja_runs(id, agent, session, model, input, output, status, started_at,
				  duration_ms, ttft_ms, prompt_tokens, completion_tokens, model_calls, model_ms, tool_calls, tool_errors,
				  repairs, error, source, trace)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
			.params(r.id(), r.agent(), r.session(), r.model(), r.input(), r.output(), r.status(), r.startedAt(),
					r.durationMs(), r.ttftMs(), r.promptTokens(), r.completionTokens(), r.modelCalls(), r.modelMs(), r.toolCalls(),
					r.toolErrors(), r.repairs(), r.error(), r.source(), JSON.writeValueAsString(trace))
			.update();
	}

	public List<RunRecord> list(String agent, String source, int limit) {
		return list(agent, source, null, limit);
	}

	/** The latest runs, newest first; each filter is skipped when blank. */
	public List<RunRecord> list(String agent, String source, String session, int limit) {
		StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM forja_runs WHERE 1 = 1");
		List<Object> params = new ArrayList<>();
		if (agent != null && !agent.isBlank()) {
			sql.append(" AND agent = ?");
			params.add(agent);
		}
		if (source != null && !source.isBlank()) {
			sql.append(" AND source = ?");
			params.add(source);
		}
		if (session != null && !session.isBlank()) {
			sql.append(" AND session = ?");
			params.add(session);
		}
		sql.append(" ORDER BY started_at DESC LIMIT ?");
		params.add(limit);
		return this.jdbc.sql(sql.toString()).params(params).query(RunStore::map).list();
	}

	public RunWithTrace get(String id) {
		return this.jdbc.sql("SELECT " + COLUMNS + ", trace FROM forja_runs WHERE id = ?")
			.param(id)
			.query((rs, i) -> new RunWithTrace(map(rs, i),
					JSON.readValue(rs.getString("trace"), new TypeReference<List<ForjaEvent>>() {
					})))
			.optional()
			.orElseThrow(() -> new IllegalArgumentException("No run " + id));
	}

	/** The latest runs of an agent (or flow) on one model that ended well, newest first (no traces). */
	public List<RunRecord> recentCompleted(String agent, String model, int limit) {
		return this.jdbc
			.sql("SELECT " + COLUMNS + " FROM forja_runs WHERE agent = ? AND model = ? AND status = 'completed'"
					+ " ORDER BY started_at DESC LIMIT ?")
			.params(agent, model, limit)
			.query(RunStore::map)
			.list();
	}

	/** Every run started after {@code since}, oldest first (no traces). */
	public List<RunRecord> since(long since) {
		return this.jdbc.sql("SELECT " + COLUMNS + " FROM forja_runs WHERE started_at >= ? ORDER BY started_at")
			.param(since)
			.query(RunStore::map)
			.list();
	}

	/** Per model numbers for an agent (or all agents), for runs started after {@code since}. */
	public List<ModelStats> stats(String agent, long since) {
		List<RunRecord> runs = this.jdbc
			.sql("SELECT " + COLUMNS + " FROM forja_runs WHERE started_at >= ?"
					+ (agent == null || agent.isBlank() ? "" : " AND agent = ?") + " ORDER BY started_at")
			.params(agent == null || agent.isBlank() ? List.of(since) : List.of(since, agent))
			.query(RunStore::map)
			.list();
		Map<String, List<RunRecord>> byModel = new java.util.TreeMap<>();
		runs.forEach(r -> byModel.computeIfAbsent(r.model() == null ? "?" : r.model(), k -> new ArrayList<>()).add(r));
		List<ModelStats> stats = new ArrayList<>();
		byModel.forEach((model, list) -> stats.add(ModelStats.of(model, list)));
		return stats;
	}

	/** What a run's paid models cost: kept apart from the run, so a cleared history keeps the month's spend. */
	public void recordSpend(String runId, String agent, double usd, long at) {
		this.jdbc.sql("INSERT OR REPLACE INTO forja_spend(run_id, agent, usd, at) VALUES (?, ?, ?, ?)")
			.params(runId, agent, usd, at)
			.update();
	}

	/** What an agent's paid models cost since a moment (e.g. the start of the month). */
	public double spentSince(String agent, long since) {
		Double sum = this.jdbc.sql("SELECT SUM(usd) FROM forja_spend WHERE agent = ? AND at >= ?")
			.params(agent, since)
			.query(Double.class)
			.optional()
			.orElse(0.0);
		return sum == null ? 0 : sum;
	}

	/** Spend per agent since a moment. */
	public Map<String, Double> spendByAgent(long since) {
		Map<String, Double> out = new java.util.TreeMap<>();
		this.jdbc.sql("SELECT agent, SUM(usd) AS usd FROM forja_spend WHERE at >= ? GROUP BY agent")
			.param(since)
			.query((rs, i) -> Map.entry(rs.getString("agent"), rs.getDouble("usd")))
			.list()
			.forEach(e -> out.put(e.getKey(), e.getValue()));
		return out;
	}

	/** Links a run to the one it did again from a step (see {@link Replay}). */
	public void saveReplay(String runId, String replayOf, int step, Map<String, Object> changes) {
		this.jdbc.sql("INSERT OR REPLACE INTO forja_replays(run_id, replay_of, step, changes, created_at) VALUES (?, ?, ?, ?, ?)")
			.params(runId, replayOf, step, JSON.writeValueAsString(changes == null ? Map.of() : changes),
					System.currentTimeMillis())
			.update();
	}

	/** The run this one did again, when it is a replay. */
	public java.util.Optional<ReplayLink> replayOf(String runId) {
		return this.jdbc.sql("SELECT run_id, replay_of, step, changes, created_at FROM forja_replays WHERE run_id = ?")
			.param(runId)
			.query(RunStore::link)
			.optional();
	}

	/** The replays made of a run, oldest first. */
	public List<ReplayLink> replaysOf(String runId) {
		return this.jdbc
			.sql("SELECT run_id, replay_of, step, changes, created_at FROM forja_replays WHERE replay_of = ? ORDER BY created_at")
			.param(runId)
			.query(RunStore::link)
			.list();
	}

	private static ReplayLink link(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String changes = rs.getString("changes");
		return new ReplayLink(rs.getString("run_id"), rs.getString("replay_of"), rs.getInt("step"),
				changes == null ? Map.of() : JSON.readValue(changes, new TypeReference<Map<String, Object>>() {
				}), rs.getLong("created_at"));
	}

	/** A replay: {@code runId} did {@code replayOf} again from its step {@code step}. */
	public record ReplayLink(String runId, String replayOf, int step, Map<String, Object> changes, long createdAt) {
	}

	/** The latest runs of an agent with their traces, newest first. */
	public List<RunWithTrace> recentWithTraces(String agent, int limit) {
		return this.jdbc.sql("SELECT " + COLUMNS + ", trace FROM forja_runs WHERE agent = ? ORDER BY started_at DESC LIMIT ?")
			.params(agent, limit)
			.query((rs, i) -> new RunWithTrace(map(rs, i), readTrace(rs.getString("trace"))))
			.list();
	}

	/** Keeps that the user said no to an action, so the run it came from can become a Crivo case. */
	public void markDeclined(String confirmationId, String agent, String tool) {
		this.jdbc.sql("INSERT OR REPLACE INTO forja_kv(ns, key, value, updated_at) VALUES ('confirm-declined', ?, ?, ?)")
			.params(confirmationId, JSON.writeValueAsString(Map.of("agent", agent, "tool", tool)), System.currentTimeMillis())
			.update();
	}

	/** The ids of the confirmations the user declined. */
	public java.util.Set<String> declined() {
		return new java.util.HashSet<>(this.jdbc.sql("SELECT key FROM forja_kv WHERE ns = 'confirm-declined'")
			.query(String.class)
			.list());
	}

	private static List<ForjaEvent> readTrace(String trace) {
		try {
			return trace == null ? List.of() : JSON.readValue(trace, new TypeReference<List<ForjaEvent>>() {
			});
		}
		catch (RuntimeException ex) {
			return List.of();
		}
	}

	public int clear(String agent) {
		return agent == null ? this.jdbc.sql("DELETE FROM forja_runs").update()
				: this.jdbc.sql("DELETE FROM forja_runs WHERE agent = ?").param(agent).update();
	}

	private static final String COLUMNS = "id, agent, session, model, input, output, status, started_at, duration_ms, "
			+ "ttft_ms, prompt_tokens, completion_tokens, model_calls, model_ms, tool_calls, tool_errors, repairs, error, source";

	private static RunRecord map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new RunRecord(rs.getString("id"), rs.getString("agent"), rs.getString("session"), rs.getString("model"),
				rs.getString("input"), rs.getString("output"), rs.getString("status"), rs.getLong("started_at"),
				rs.getLong("duration_ms"), rs.getLong("ttft_ms"), rs.getInt("prompt_tokens"),
				rs.getInt("completion_tokens"), rs.getInt("model_calls"), rs.getLong("model_ms"), rs.getInt("tool_calls"),
				rs.getInt("tool_errors"), rs.getInt("repairs"), rs.getString("error"), rs.getString("source"));
	}

	/** {@code modelMs} is the time the models spent writing tokens, so tokens / modelMs is their real speed. */
	public record RunRecord(String id, String agent, String session, String model, String input, String output,
			String status, long startedAt, long durationMs, long ttftMs, int promptTokens, int completionTokens,
			int modelCalls, long modelMs, int toolCalls, int toolErrors, int repairs, String error, String source) {
	}

	public record RunWithTrace(RunRecord run, List<ForjaEvent> trace) {
	}

	public record ModelStats(String model, int runs, int failed, long p50Ms, long p95Ms, long ttftP50Ms,
			double avgCompletionTokens, double tokensPerSecond, double toolCallsPerRun, double toolErrorRate,
			double repairsPerRun) {

		static ModelStats of(String model, List<RunRecord> runs) {
			List<Long> durations = runs.stream().map(RunRecord::durationMs).sorted().toList();
			List<Long> ttft = runs.stream().map(RunRecord::ttftMs).filter(t -> t > 0).sorted().toList();
			int failed = (int) runs.stream().filter(r -> !"completed".equals(r.status())).count();
			long tokens = runs.stream().mapToLong(RunRecord::completionTokens).sum();
			long time = runs.stream().mapToLong(RunRecord::modelMs).sum();
			int toolCalls = runs.stream().mapToInt(RunRecord::toolCalls).sum();
			int toolErrors = runs.stream().mapToInt(RunRecord::toolErrors).sum();
			int repairs = runs.stream().mapToInt(RunRecord::repairs).sum();
			int n = runs.size();
			return new ModelStats(model, n, failed, percentile(durations, 50), percentile(durations, 95),
					percentile(ttft, 50), n == 0 ? 0 : (double) tokens / n, time == 0 ? 0 : tokens * 1000.0 / time,
					n == 0 ? 0 : (double) toolCalls / n, toolCalls == 0 ? 0 : (double) toolErrors / toolCalls,
					n == 0 ? 0 : (double) repairs / n);
		}

		private static long percentile(List<Long> sorted, int p) {
			if (sorted.isEmpty()) {
				return 0;
			}
			int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
			return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
		}

	}

}
