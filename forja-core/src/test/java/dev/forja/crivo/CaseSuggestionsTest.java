package dev.forja.crivo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.forja.run.ForjaEvent;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;

class CaseSuggestionsTest {

	private static final AgentSpec CODER = new AgentSpec("coder", null, new AgentSpec.Models("qwen2.5:7b", null, null, null, null),
			"Write code", "auto", List.of("code"), List.of(), null, null, null, null,
			new AgentSpec.Options(0.2, 4096, 8, List.of("runCode")));

	private static final AgentSpec ASSISTANT = new AgentSpec("assistant", null,
			new AgentSpec.Models("qwen2.5:7b", null, null, null, null), "Help", "auto", List.of("tasks"),
			List.of("deleteTask"), null, null, null, null, null);

	private static RunStore.RunWithTrace run(String agent, String id, String session, long at, String input, String status,
			int repairs, String error, ForjaEvent... trace) {
		return new RunStore.RunWithTrace(new RunStore.RunRecord(id, agent, session, "qwen2.5:7b", input, "out", status, at, 8_000,
				0, 0, 0, 1, 1000, 0, 0, repairs, error, "studio"), List.of(trace));
	}

	private static ForjaEvent tool(String name, boolean ok) {
		return new ForjaEvent("tool.completed", 10, Map.of("name", name, "ok", ok, "result", ""));
	}

	@Test
	void failedRepairedAndFineRuns() {
		List<RunStore.RunWithTrace> runs = List.of(
				run("coder", "r1", "s1", 1_000, "faz uma função que valida CPF", "failed", 3, "Answered 3 times without calling runCode\nmore",
						new ForjaEvent("repair", 5, Map.of("kind", "must-use", "detail", "x"))),
				run("coder", "r2", "s2", 2_000, "Write a function that sums two numbers", "completed", 1, null,
						new ForjaEvent("repair", 5, Map.of("kind", "auto-run", "detail", "x")), tool("runCode", true)),
				run("coder", "r3", "s3", 3_000, "Write fizzbuzz", "completed", 0, null, tool("runCode", true)));

		List<CaseSuggestions.Suggestion> out = CaseSuggestions.of(CODER, runs, List.of(), Set.of(), Set.of());

		assertThat(out).extracting(CaseSuggestions.Suggestion::reason).containsExactly("failed", "repaired");
		CaseSuggestions.Suggestion failed = out.get(0);
		assertThat(failed.detail()).isEqualTo("Answered 3 times without calling runCode");
		assertThat(failed.expect().tools()).containsExactly("runCode");
		assertThat(failed.expect().toolsPass()).isTrue();
		assertThat(failed.expect().language()).isEqualTo("pt-BR");
		// twice the median of the runs that finished (8 s), at least 30 s
		assertThat(failed.expect().maxSeconds()).isEqualTo(30);
		assertThat(out.get(1).detail()).isEqualTo("auto-run");
		assertThat(out.get(1).expect().language()).isEqualTo("en");
	}

	@Test
	void askedAgainAndCorrectedInTheSameConversation() {
		List<RunStore.RunWithTrace> runs = new ArrayList<>(List.of(
				run("assistant", "a1", "s1", 1_000, "Add a task: renew my passport", "completed", 0, null, tool("addTask", true)),
				run("assistant", "a2", "s1", 60_000, "add a task:  renew my passport!", "completed", 0, null, tool("addTask", true)),
				run("assistant", "b1", "s2", 100_000, "Quanto custa o dólar hoje?", "completed", 0, null),
				run("assistant", "b2", "s2", 130_000, "Não, eu quis dizer o euro", "completed", 0, null),
				// the same words, but in another conversation and hours later: not a retry
				run("assistant", "c1", "s3", 200_000, "What is on my list?", "completed", 0, null),
				run("assistant", "c2", "s4", 9_000_000, "What is on my list?", "completed", 0, null)));

		List<CaseSuggestions.Suggestion> out = CaseSuggestions.of(ASSISTANT, runs, List.of(), Set.of(), Set.of());

		assertThat(out).extracting(CaseSuggestions.Suggestion::reason).containsExactly("corrected", "reasked");
		CaseSuggestions.Suggestion corrected = out.get(0);
		assertThat(corrected.input()).isEqualTo("Quanto custa o dólar hoje?");
		assertThat(corrected.runId()).isEqualTo("b1");
		assertThat(corrected.expect().judge()).contains("Não, eu quis dizer o euro");
		assertThat(corrected.expect().tools()).isEmpty();
		assertThat(corrected.expect().toolsPass()).isNull();
		CaseSuggestions.Suggestion reasked = out.get(1);
		assertThat(reasked.runId()).isEqualTo("a1");
		assertThat(reasked.expect().tools()).containsExactly("addTask");
	}

	@Test
	void declinedActionsDismissedAndKnownQuestions() {
		ForjaEvent ask = new ForjaEvent("confirm.required", 10, Map.of("id", "c-1", "tool", "deleteTask", "arguments", "{\"id\":3}"));
		List<RunStore.RunWithTrace> runs = List.of(
				run("assistant", "d1", "s1", 1_000, "Clean up my list", "completed", 0, null, ask, tool("listTasks", true)),
				run("assistant", "d2", "s2", 2_000, "Delete everything", "failed", 0, "boom"),
				run("assistant", "d3", "s3", 3_000, "Already a case", "failed", 0, "boom"),
				run("coder", "x1", "s4", 4_000, "another agent's run", "failed", 0, "boom"));

		List<CaseSuggestions.Suggestion> out = CaseSuggestions.of(ASSISTANT, runs, List.of("already a CASE"),
				Set.of(CaseSuggestions.id("Delete everything")), Set.of("c-1"));

		assertThat(out).hasSize(1);
		CaseSuggestions.Suggestion declined = out.get(0);
		assertThat(declined.reason()).isEqualTo("declined");
		assertThat(declined.detail()).isEqualTo("deleteTask({\"id\":3})");
		assertThat(declined.expect().tools()).containsExactly("listTasks");
		assertThat(declined.expect().judge()).contains("declined deleteTask");
	}

	@Test
	void oneSuggestionPerQuestionWithTheWorstReason() {
		List<RunStore.RunWithTrace> runs = List.of(
				run("coder", "r1", "s1", 1_000, "Write fizzbuzz", "completed", 2, null),
				run("coder", "r2", "s2", 2_000, "write FizzBuzz", "failed", 0, "timeout"),
				run("coder", "r3", "s3", 3_000, "Write fizzbuzz", "completed", 1, null));

		List<CaseSuggestions.Suggestion> out = CaseSuggestions.of(CODER, runs, List.of(), Set.of(), Set.of());

		assertThat(out).hasSize(1);
		assertThat(out.get(0).reason()).isEqualTo("failed");
		assertThat(out.get(0).runId()).isEqualTo("r2");
		assertThat(CaseSuggestions.id("Write fizzbuzz")).isEqualTo(CaseSuggestions.id(" write  FIZZBUZZ "));
	}

	@Test
	void crivoRunsAreNotConversations() {
		RunStore.RunWithTrace crivo = new RunStore.RunWithTrace(new RunStore.RunRecord("k1", "coder", null, "m", "Write fizzbuzz", "",
				"failed", 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, "boom", "crivo"), List.of());
		assertThat(CaseSuggestions.of(CODER, List.of(crivo), List.of(), Set.of(), Set.of())).isEmpty();
	}

	@Test
	void anAcceptedSuggestionIsWrittenWithEveryCheck(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
		java.nio.file.Files.writeString(dir.resolve("coder.yaml"), "# my cases\nminScore: 70\ncases:\n  - id: old\n    input: hi\n");
		Crivo crivo = new Crivo(dir, null, null, null);
		String id = crivo.addCase("coder", "faz uma função que valida CPF",
				new CrivoSpec.Expect(List.of("runCode"), List.of(), Map.of(), List.of("(?i)cpf"), true, "pt-BR", 60,
						"Says \"which\" checks passed."),
				"from a real run (failed): r1");

		assertThat(id).isEqualTo("faz-uma-funcao-que-valida-cpf");
		String text = java.nio.file.Files.readString(dir.resolve("coder.yaml"));
		assertThat(text).startsWith("# my cases\n").contains("  # from a real run (failed): r1\n  - id: faz-uma-funcao-que-valida-cpf");
		CrivoSpec spec = crivo.spec("coder");
		assertThat(spec.minScore()).isEqualTo(70);
		assertThat(spec.cases()).hasSize(2);
		CrivoSpec.Expect e = spec.cases().get(1).expect();
		assertThat(e.tools()).containsExactly("runCode");
		assertThat(e.answer()).containsExactly("(?i)cpf");
		assertThat(e.toolsPass()).isTrue();
		assertThat(e.language()).isEqualTo("pt-BR");
		assertThat(e.maxSeconds()).isEqualTo(60);
		assertThat(e.judge()).isEqualTo("Says \"which\" checks passed.");
	}

	@Test
	void timeLimitFollowsTheAgent() {
		List<RunStore.RunWithTrace> slow = List.of(
				new RunStore.RunWithTrace(new RunStore.RunRecord("1", "coder", null, "m", "a", "", "completed", 1, 41_000, 0, 0, 0, 0, 0, 0, 0, 0, null, "api"), List.of()),
				new RunStore.RunWithTrace(new RunStore.RunRecord("2", "coder", null, "m", "b", "", "completed", 2, 50_000, 0, 0, 0, 0, 0, 0, 0, 0, null, "api"), List.of()),
				new RunStore.RunWithTrace(new RunStore.RunRecord("3", "coder", null, "m", "c", "", "completed", 3, 90_000, 0, 0, 0, 0, 0, 0, 0, 0, null, "api"), List.of()));
		assertThat(CaseSuggestions.maxSeconds(slow)).isEqualTo(100);
		assertThat(CaseSuggestions.maxSeconds(List.of())).isEqualTo(120);
	}

}
