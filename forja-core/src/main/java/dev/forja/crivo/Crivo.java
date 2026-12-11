package dev.forja.crivo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.model.OllamaModels;
import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Puts an agent through its cases on every model you choose, and ranks the models. Each
 * model is loaded once (and the load time measured apart), then runs all the cases, so a
 * CPU box does not keep swapping models in and out of memory.
 */
public class Crivo {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final Path dir;

	private final AgentRunner runner;

	private final OllamaModels models;

	private final JdbcClient jdbc;

	private final YAMLMapper yaml = YAMLMapper.builder()
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	public Crivo(Path dir, AgentRunner runner, OllamaModels models, JdbcClient jdbc) {
		this.dir = dir;
		this.runner = runner;
		this.models = models;
		this.jdbc = jdbc;
	}

	public CrivoSpec spec(String agent) {
		Path file = this.dir.resolve(agent + ".yaml");
		if (!Files.exists(file)) {
			return new CrivoSpec(List.of());
		}
		try {
			return this.yaml.readValue(Files.readString(file, StandardCharsets.UTF_8), CrivoSpec.class);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public String specText(String agent) {
		Path file = this.dir.resolve(agent + ".yaml");
		try {
			return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "cases: []\n";
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Reads a case file, failing on one that does not parse. */
	public CrivoSpec parse(String text) {
		return this.yaml.readValue(text, CrivoSpec.class);
	}

	public void saveSpecText(String agent, String text) {
		this.yaml.readValue(text, CrivoSpec.class);
		try {
			Files.createDirectories(this.dir);
			Files.writeString(this.dir.resolve(agent + ".yaml"), text, StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Runs every case on every model, reporting progress to {@code sink}. */
	public List<ModelResult> run(String agent, List<String> modelNames, Consumer<ForjaEvent> sink) {
		CrivoSpec spec = spec(agent);
		String batch = UUID.randomUUID().toString().substring(0, 8);
		long t0 = System.currentTimeMillis();
		List<ModelResult> results = new ArrayList<>();
		for (String model : modelNames) {
			long loadMs = warmUp(model);
			emit(sink, t0, "crivo.model", Map.of("model", model, "loadMs", loadMs, "cases", spec.cases().size()));
			List<CaseResult> cases = new ArrayList<>();
			for (CrivoSpec.Case c : spec.cases()) {
				AgentRunner.Result result = this.runner.run(
						new AgentRunner.Request(agent, null, null, c.input(), List.of(), model, "crivo"), null,
						Duration.ofMinutes(5));
				CrivoScore.Verdict verdict = c.expect().judge() == null || c.expect().judge().isBlank() ? null
						: judge(spec.judgeModel() == null || spec.judgeModel().isBlank() ? model : spec.judgeModel(),
								c.input(), result.output(), c.expect().judge());
				CrivoScore.Score score = CrivoScore.score(c.expect(), result.trace(), result.output(),
						result.completed(), result.record().durationMs(), verdict, spec.minScore());
				CaseResult cr = new CaseResult(c.id(), score.points(), score.passed(), result.record().durationMs(),
						result.record().ttftMs(), result.record().completionTokens(), result.record().modelMs(),
						result.record().toolCalls(), result.record().repairs(), score.notes(), result.record().id(),
						result.output());
				cases.add(cr);
				this.jdbc.sql("""
						INSERT INTO forja_crivo(batch, agent, model, case_id, score, passed, duration_ms, ttft_ms,
						  completion_tokens, tool_calls, repairs, detail, run_id, run_at)
						VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
					.params(batch, agent, model, c.id(), cr.score(), cr.passed() ? 1 : 0, cr.durationMs(), cr.ttftMs(),
							cr.completionTokens(), cr.toolCalls(), cr.repairs(), String.join("; ", cr.notes()),
							cr.runId(), System.currentTimeMillis())
					.update();
				Map<String, Object> data = new LinkedHashMap<>();
				data.put("model", model);
				data.put("case", c.id());
				data.put("score", cr.score());
				data.put("passed", cr.passed());
				data.put("durationMs", cr.durationMs());
				data.put("repairs", cr.repairs());
				data.put("notes", cr.notes());
				emit(sink, t0, "crivo.case", data);
			}
			ModelResult mr = ModelResult.of(model, loadMs, cases, spec.minScore());
			results.add(mr);
			emit(sink, t0, "crivo.result", JSON.convertValue(mr, Map.class));
		}
		emit(sink, t0, "crivo.done", Map.of("batch", batch));
		return results;
	}

	/** The latest result of each model for an agent, best first. */
	public List<Map<String, Object>> leaderboard(String agent) {
		return this.jdbc.sql("""
				SELECT model, COUNT(*) AS cases, AVG(score) AS score, SUM(passed) AS passed,
				  AVG(duration_ms) AS avg_ms, AVG(ttft_ms) AS ttft_ms, SUM(completion_tokens) AS tokens,
				  SUM(repairs) AS repairs, MAX(run_at) AS run_at, batch
				FROM forja_crivo c
				WHERE agent = ? AND batch = (SELECT batch FROM forja_crivo WHERE agent = c.agent AND model = c.model
				  ORDER BY run_at DESC LIMIT 1)
				GROUP BY model ORDER BY score DESC, avg_ms ASC""")
			.param(agent)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("model", rs.getString("model"));
				row.put("cases", rs.getInt("cases"));
				row.put("score", Math.round(rs.getDouble("score") * 10) / 10.0);
				row.put("passed", rs.getInt("passed"));
				row.put("avgMs", Math.round(rs.getDouble("avg_ms")));
				row.put("ttftMs", Math.round(rs.getDouble("ttft_ms")));
				row.put("repairs", rs.getInt("repairs"));
				row.put("runAt", rs.getLong("run_at"));
				return row;
			})
			.list();
	}

	/** The share of cases a model must pass to be recommended. */
	public static final double RECOMMEND_PASS = 0.8;

	/**
	 * The smallest model that passes the agent's cases (at least {@link #RECOMMEND_PASS} of
	 * them on its latest Crivo run): local models by size first, paid ones last. Empty when no
	 * model passed, or the Crivo never ran.
	 */
	public Optional<Map<String, Object>> recommend(String agent) {
		List<Map<String, Object>> board = leaderboard(agent);
		Map<String, Long> sizes = new java.util.HashMap<>();
		try {
			this.models.list().forEach(m -> sizes.put(m.name(), m.provider() == null ? m.size() : Long.MAX_VALUE));
		}
		catch (RuntimeException ex) {
			// without Ollama, the order of the board stands
		}
		return board.stream()
			.filter(r -> ((Number) r.get("cases")).intValue() > 0
					&& ((Number) r.get("passed")).doubleValue() / ((Number) r.get("cases")).intValue() >= RECOMMEND_PASS)
			.min(java.util.Comparator.<Map<String, Object>>comparingLong(r -> sizes.getOrDefault(String.valueOf(r.get("model")), Long.MAX_VALUE - 1))
				.thenComparingLong(r -> ((Number) r.get("avgMs")).longValue()))
			.map(r -> {
				Map<String, Object> out = new LinkedHashMap<>(r);
				out.put("passRate", Math.round(((Number) r.get("passed")).doubleValue() * 100 / ((Number) r.get("cases")).intValue()));
				out.put("compared", board.size());
				return out;
			});
	}

	public List<Map<String, Object>> cases(String agent, String model) {
		return this.jdbc.sql("""
				SELECT case_id, score, passed, duration_ms, repairs, detail, run_id FROM forja_crivo c
				WHERE agent = ? AND model = ? AND batch = (SELECT batch FROM forja_crivo WHERE agent = ? AND model = ?
				  ORDER BY run_at DESC LIMIT 1) ORDER BY id""")
			.params(agent, model, agent, model)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("case", rs.getString(1));
				row.put("score", rs.getDouble(2));
				row.put("passed", rs.getInt(3) == 1);
				row.put("durationMs", rs.getLong(4));
				row.put("repairs", rs.getInt(5));
				row.put("notes", rs.getString(6));
				row.put("runId", rs.getString(7));
				return row;
			})
			.list();
	}

	public int clear(String agent) {
		return agent == null ? this.jdbc.sql("DELETE FROM forja_crivo").update()
				: this.jdbc.sql("DELETE FROM forja_crivo WHERE agent = ?").param(agent).update();
	}

	/**
	 * Asks a model whether an answer does what the rubric says. It answers in JSON; anything
	 * else counts as "no", with what it said as the reason.
	 */
	CrivoScore.Verdict judge(String model, String input, String output, String rubric) {
		String prompt = """
				You grade the answer of an AI agent. Be strict and fair: judge only what the rubric asks.

				The user asked:
				<<<
				%s
				>>>

				The agent answered:
				<<<
				%s
				>>>

				Rubric: %s

				Reply with only this JSON: {"pass": true or false, "reason": "one short sentence"}""".formatted(
				input, output == null ? "" : output, rubric);
		try {
			String text = this.models.chat(model, 0.0, OllamaModels.DEFAULT_CONTEXT)
				.call(new Prompt(prompt))
				.getResult()
				.getOutput()
				.getText();
			text = text == null ? "" : text.strip();
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{[\\s\\S]*}").matcher(text);
			if (m.find()) {
				try {
					var node = JSON.readTree(m.group());
					boolean pass = node.path("pass").asBoolean(false);
					String reason = node.path("reason").asString("");
					return new CrivoScore.Verdict(pass, reason.isBlank() ? (pass ? "ok" : "no reason given") : reason);
				}
				catch (RuntimeException ex) {
					// fall through
				}
			}
			return new CrivoScore.Verdict(false, "unreadable verdict: " + (text.length() > 120 ? text.substring(0, 120) + "…" : text));
		}
		catch (RuntimeException ex) {
			return new CrivoScore.Verdict(false, "the judge failed: " + ex.getMessage());
		}
	}

	/**
	 * Adds a case to an agent's file, keeping what is there (comments included). It is written
	 * out with the checks it can know, and the others as comments to fill in.
	 */
	public String addCase(String agent, String input, List<String> tools, boolean toolsPass, String language) {
		if (input == null || input.isBlank()) {
			throw new IllegalArgumentException("The case needs an input");
		}
		String id = newCaseId(agent, input);
		StringBuilder c = new StringBuilder();
		c.append("  - id: ").append(id).append('\n');
		c.append("    input: ").append(JSON.writeValueAsString(input.strip())).append('\n');
		c.append("    expect:\n");
		if (tools != null && !tools.isEmpty()) {
			c.append("      tools: [").append(String.join(", ", tools)).append("]\n");
			if (toolsPass) {
				c.append("      toolsPass: true\n");
			}
		}
		else {
			c.append("      notTools: [\"*\"]\n");
		}
		if (language != null && !language.isBlank()) {
			c.append("      language: ").append(language).append('\n');
		}
		c.append("      # answer: [\"(?i)a word the answer must have\"]\n");
		c.append("      # judge: what a good answer does, in plain words\n");
		c.append("      # maxSeconds: 120\n");
		insertCase(agent, c.toString());
		return id;
	}

	/**
	 * Adds a case with every check already chosen (a suggestion from a real conversation, edited
	 * by the person), keeping what the file has. {@code note} becomes a comment above it.
	 */
	public String addCase(String agent, String input, CrivoSpec.Expect expect, String note) {
		if (input == null || input.isBlank()) {
			throw new IllegalArgumentException("The case needs an input");
		}
		CrivoSpec.Expect e = expect == null ? new CrivoSpec.Expect(null, null, null, null) : expect;
		String id = newCaseId(agent, input);
		StringBuilder c = new StringBuilder();
		if (note != null && !note.isBlank()) {
			c.append("  # ").append(note.replaceAll("\\s+", " ").strip()).append('\n');
		}
		c.append("  - id: ").append(id).append('\n');
		c.append("    input: ").append(JSON.writeValueAsString(input.strip())).append('\n');
		c.append("    expect:\n");
		if (!e.tools().isEmpty()) {
			c.append("      tools: ").append(JSON.writeValueAsString(e.tools())).append('\n');
		}
		if (!e.notTools().isEmpty()) {
			c.append("      notTools: ").append(JSON.writeValueAsString(e.notTools())).append('\n');
		}
		if (!e.args().isEmpty()) {
			c.append("      args: ").append(JSON.writeValueAsString(e.args())).append('\n');
		}
		if (!e.answer().isEmpty()) {
			c.append("      answer: ").append(JSON.writeValueAsString(e.answer())).append('\n');
		}
		if (Boolean.TRUE.equals(e.toolsPass())) {
			c.append("      toolsPass: true\n");
		}
		if (e.language() != null && !e.language().isBlank()) {
			c.append("      language: ").append(JSON.writeValueAsString(e.language().strip())).append('\n');
		}
		if (e.maxSeconds() != null && e.maxSeconds() > 0) {
			c.append("      maxSeconds: ").append(e.maxSeconds()).append('\n');
		}
		if (e.judge() != null && !e.judge().isBlank()) {
			c.append("      judge: ").append(JSON.writeValueAsString(e.judge().strip())).append('\n');
		}
		insertCase(agent, c.toString());
		return id;
	}

	private String newCaseId(String agent, String input) {
		CrivoSpec spec = spec(agent);
		String base = slug(input);
		String id = base;
		for (int i = 2; true; i++) {
			String candidate = id;
			if (spec.cases().stream().noneMatch(c -> candidate.equals(c.id()))) {
				return id;
			}
			id = base + "-" + i;
		}
	}

	private void insertCase(String agent, String c) {
		String text = specText(agent).replaceAll("(?m)^cases:\\s*\\[\\s*]\\s*$", "cases:");
		if (!text.isEmpty() && !text.endsWith("\n")) {
			text += "\n";
		}
		java.util.regex.Matcher head = java.util.regex.Pattern.compile("(?m)^cases:\\s*$").matcher(text);
		if (!head.find()) {
			saveSpecText(agent, text + "cases:\n" + c);
			return;
		}
		// the case goes at the end of the cases list, before the next top-level key if there is one
		int from = text.indexOf('\n', head.end()) + 1;
		java.util.regex.Matcher next = java.util.regex.Pattern.compile("(?m)^[^\\s#-]").matcher(text);
		int at = from == 0 ? text.length() : (next.find(from) ? next.start() : text.length());
		saveSpecText(agent, text.substring(0, at) + c + text.substring(at));
	}

	private static String slug(String input) {
		String plain = java.text.Normalizer.normalize(input.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "")
			.replaceAll("[^a-z0-9]+", "-")
			.replaceAll("(^-+|-+$)", "");
		if (plain.length() > 40) {
			plain = plain.substring(0, 40).replaceAll("-[^-]*$", "");
		}
		return plain.isEmpty() ? "case" : plain;
	}

	private long warmUp(String model) {
		long start = System.currentTimeMillis();
		try {
			this.models.chat(model, 0.0, OllamaModels.DEFAULT_CONTEXT).call(new Prompt("Reply with OK."));
		}
		catch (RuntimeException ex) {
			// the cases will report the failure
		}
		return System.currentTimeMillis() - start;
	}

	private static void emit(Consumer<ForjaEvent> sink, long t0, String type, Map<String, Object> data) {
		if (sink != null) {
			try {
				sink.accept(new ForjaEvent(type, System.currentTimeMillis() - t0, data));
			}
			catch (RuntimeException ex) {
				// viewer gone
			}
		}
	}

	public record CaseResult(String id, double score, boolean passed, long durationMs, long ttftMs,
			int completionTokens, long modelMs, int toolCalls, int repairs, List<String> notes, String runId,
			String output) {
	}

	/**
	 * @param ok whether the model passed the Crivo: every case passed and its mean score reached
	 * the file's minScore
	 * @param failures the cases that did not pass, with why
	 */
	public record ModelResult(String model, long loadMs, double score, int passed, int cases, long avgMs,
			long avgTtftMs, double tokensPerSecond, int repairs, boolean ok, List<Map<String, Object>> failures) {

		static ModelResult of(String model, long loadMs, List<CaseResult> cases, int minScore) {
			int n = cases.size();
			double score = cases.stream().mapToDouble(CaseResult::score).average().orElse(0);
			long tokens = cases.stream().mapToLong(CaseResult::completionTokens).sum();
			long modelMs = cases.stream().mapToLong(CaseResult::modelMs).sum();
			return new ModelResult(model, loadMs, Math.round(score * 10) / 10.0,
					(int) cases.stream().filter(CaseResult::passed).count(), n,
					n == 0 ? 0 : Math.round(cases.stream().mapToLong(CaseResult::durationMs).average().orElse(0)),
					n == 0 ? 0 : Math.round(cases.stream().mapToLong(CaseResult::ttftMs).average().orElse(0)),
					modelMs == 0 ? 0 : Math.round(tokens * 10000.0 / modelMs) / 10.0,
					cases.stream().mapToInt(CaseResult::repairs).sum(),
						n > 0 && cases.stream().allMatch(CaseResult::passed) && score >= minScore,
						cases.stream()
							.filter(c -> !c.passed())
							.map(c -> Map.<String, Object>of("case", c.id(), "score", c.score(), "notes", c.notes(),
									"runId", c.runId() == null ? "" : c.runId()))
							.toList());
		}

	}

}
