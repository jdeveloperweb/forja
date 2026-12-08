package dev.forja.crivo;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.forja.run.ForjaEvent;

class CrivoEvalsTest {

	static ForjaEvent started(String tool) {
		return new ForjaEvent("tool.started", 0, Map.of("name", tool, "arguments", "{}"));
	}

	static ForjaEvent completed(String tool, boolean ok) {
		return new ForjaEvent("tool.completed", 0, Map.of("name", tool, "ok", ok, "result", ""));
	}

	static CrivoSpec.Expect expect(Boolean toolsPass, String language, Integer maxSeconds, String judge) {
		return new CrivoSpec.Expect(List.of("runCode"), null, null, null, toolsPass, language, maxSeconds, judge);
	}

	@Test
	void allGatesMetPasses() {
		var trace = List.of(started("runCode"), completed("runCode", false), started("runCode"), completed("runCode", true));
		var score = CrivoScore.score(expect(true, "pt-BR", 120, "has code"), trace, "Aqui está a função, e os testes passaram.",
				true, 30_000, new CrivoScore.Verdict(true, "ok"), 80);
		assertThat(score.passed()).isTrue();
		assertThat(score.points()).isEqualTo(100);
	}

	@Test
	void eachGateFailsTheCase() {
		var good = List.of(started("runCode"), completed("runCode", true));
		var bad = List.of(started("runCode"), completed("runCode", false));
		String pt = "Aqui está a função, e os testes passaram.";

		var failedTool = CrivoScore.score(expect(true, null, null, null), bad, pt, true, 1000, null, 80);
		assertThat(failedTool.passed()).isFalse();
		assertThat(failedTool.points()).isEqualTo(CrivoScore.GATE_CAP);
		assertThat(failedTool.notes()).contains("the last runCode call failed");

		var english = CrivoScore.score(expect(null, "pt-BR", null, null), good, "Here is the function and the tests passed.", true, 1000, null, 80);
		assertThat(english.passed()).isFalse();
		assertThat(english.notes().get(0)).contains("answered in English");

		var slow = CrivoScore.score(expect(null, null, 10, null), good, pt, true, 30_000, null, 80);
		assertThat(slow.passed()).isFalse();
		assertThat(slow.notes().get(0)).contains("took 30 s");

		var judged = CrivoScore.score(expect(null, null, null, "has code"), good, pt, true, 1000,
				new CrivoScore.Verdict(false, "there is no code"), 80);
		assertThat(judged.passed()).isFalse();
		assertThat(judged.notes()).contains("judge: there is no code");
	}

	@Test
	void languagesMatchByFamily() {
		assertThat(CrivoScore.sameLanguage("pt-BR", "Brazilian Portuguese")).isTrue();
		assertThat(CrivoScore.sameLanguage("português", "Brazilian Portuguese")).isTrue();
		assertThat(CrivoScore.sameLanguage("en", "English")).isTrue();
		assertThat(CrivoScore.sameLanguage("pt", "Spanish")).isFalse();
		assertThat(CrivoScore.sameLanguage("pt", null)).isFalse();
	}

	@Test
	void aConversationBecomesACase(@TempDir Path dir) throws Exception {
		Files.writeString(dir.resolve("coder.yaml"), "# my cases\ncases: []\n");
		Crivo crivo = new Crivo(dir, null, null, null);
		String id = crivo.addCase("coder", "faz uma função que valida CPF", List.of("runCode"), true, "Brazilian Portuguese");
		String again = crivo.addCase("coder", "faz uma função que valida CPF", List.of("runCode"), true, null);
		assertThat(id).isEqualTo("faz-uma-funcao-que-valida-cpf");
		assertThat(again).isEqualTo("faz-uma-funcao-que-valida-cpf-2");

		CrivoSpec spec = crivo.spec("coder");
		assertThat(spec.cases()).hasSize(2);
		assertThat(spec.minScore()).isEqualTo(80);
		CrivoSpec.Case c = spec.cases().get(0);
		assertThat(c.input()).isEqualTo("faz uma função que valida CPF");
		assertThat(c.expect().tools()).containsExactly("runCode");
		assertThat(c.expect().toolsPass()).isTrue();
		assertThat(c.expect().language()).isEqualTo("Brazilian Portuguese");
		assertThat(Files.readString(dir.resolve("coder.yaml"))).contains("# judge:");
	}

	@Test
	void aCaseGoesInsideTheListEvenWithKeysAfterIt(@TempDir Path dir) throws Exception {
		Files.writeString(dir.resolve("a.yaml"), "cases:\n  - id: first\n    input: oi\nminScore: 70\n");
		Crivo crivo = new Crivo(dir, null, null, null);
		crivo.addCase("a", "Thanks, that's all!", List.of(), false, "English");
		CrivoSpec spec = crivo.spec("a");
		assertThat(spec.cases()).extracting(CrivoSpec.Case::id).containsExactly("first", "thanks-that-s-all");
		assertThat(spec.minScore()).isEqualTo(70);
		assertThat(spec.cases().get(1).expect().notTools()).containsExactly("*");
	}

	@Test
	void theFileReadsEveryField(@TempDir Path dir) throws Exception {
		Files.writeString(dir.resolve("a.yaml"), """
				judgeModel: qwen2.5:7b
				minScore: 90
				cases:
				  - id: x
				    input: oi
				    expect:
				      notTools: ["*"]
				      language: pt-BR
				      maxSeconds: 30
				      judge: Cumprimenta de volta.
				""");
		CrivoSpec spec = new Crivo(dir, null, null, null).spec("a");
		assertThat(spec.judgeModel()).isEqualTo("qwen2.5:7b");
		assertThat(spec.minScore()).isEqualTo(90);
		assertThat(spec.cases().get(0).expect().judge()).isEqualTo("Cumprimenta de volta.");
		assertThat(spec.cases().get(0).expect().maxSeconds()).isEqualTo(30);
	}

}
