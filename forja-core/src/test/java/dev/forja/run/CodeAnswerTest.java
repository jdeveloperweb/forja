package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CodeAnswerTest {

	@Test
	void keepsOnlyTheCodeAndDropsTheChecks() {
		String answer = "Aqui está:\n\n```ts\nconsole.log(\"Olá, mundo!\");\nreturn [{ case: \"hello world\", got: \"Olá, mundo!\", expected: \"Olá, mundo!\" }];\n```\n\nAll checks right.";
		assertThat(CodeAnswer.of(answer)).isEqualTo("```ts\nconsole.log(\"Olá, mundo!\");\n```");
	}

	@Test
	void dropsMultilineChecksButKeepsReturnsInsideFunctions() {
		String code = "function isEven(n: number): boolean {\n  return n % 2 === 0;\n}\n\nreturn [\n  { case: \"2\", got: isEven(2), expected: true },\n  { case: \"3\", got: isEven(3), expected: false },\n];";
		assertThat(CodeAnswer.of("```typescript\n" + code + "\n```"))
			.isEqualTo("```typescript\nfunction isEven(n: number): boolean {\n  return n % 2 === 0;\n}\n```");
	}

	@Test
	void keepsCodeWithoutChecksAsItIs() {
		String answer = "```java\n// Não foi executado aqui.\npublic class Hello {}\n```";
		assertThat(CodeAnswer.of("Segue o código:\n" + answer + "\nNão rodei.")).isEqualTo(answer);
	}

	@Test
	void joinsSeveralBlocksAndLeavesPlainTextAlone() {
		assertThat(CodeAnswer.of("```ts\nconst a = 1;\n```\ne\n```ts\nconst b = 2;\n```")).isEqualTo("```ts\nconst a = 1;\n\nconst b = 2;\n```");
		assertThat(CodeAnswer.of("Não consegui escrever o código.")).isEqualTo("Não consegui escrever o código.");
	}

	@Test
	void bareCodeIsFenced() {
		assertThat(CodeAnswer.of("console.log('Hello, world!');")).isEqualTo("```\nconsole.log('Hello, world!');\n```");
		assertThat(CodeAnswer.of("function f() {\n  return 1;\n}\nreturn [{ case: \"a\", got: f(), expected: 1 }];"))
			.isEqualTo("```\nfunction f() {\n  return 1;\n}\n```");
		assertThat(CodeAnswer.of("Aqui está o código.\nconsole.log(1);")).isEqualTo("Aqui está o código.\nconsole.log(1);");
	}

	@Test
	void theCodeToRunKeepsTheChecks() {
		assertThat(CodeAnswer.code("Aqui:\n```ts\nconst a = 1;\nreturn [{ case: \"a\", got: a, expected: 1 }];\n```\nPronto."))
			.isEqualTo("const a = 1;\nreturn [{ case: \"a\", got: a, expected: 1 }];");
		assertThat(CodeAnswer.code("console.log(1);")).isEqualTo("console.log(1);");
		assertThat(CodeAnswer.code("Não consegui.")).isNull();
	}

	@Test
	void anUnclosedFenceStillCounts() {
		assertThat(CodeAnswer.of("```ts\nconst x = 1;\n")).isEqualTo("```ts\nconst x = 1;\n```");
	}

}
