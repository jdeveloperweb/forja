package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** How the runner reads a tool's answer when the agent must make it pass (options.mustUse). */
class MustUseVerdictTest {

	@Test
	void aValueReturnedPasses() {
		assertThat(AgentRunner.passed("Returned: {\"valid\":true}\n(12 ms)")).isTrue();
		assertThat(AgentRunner.passed("Printed:\nchecking\nReturned: 42\n(3 ms)")).isTrue();
		assertThat(AgentRunner.passed("Loads. Declares: convertCurrency(amount, from)")).isTrue();
	}

	@Test
	void anErrorOrNothingFails() {
		assertThat(AgentRunner.passed("Error on line 3: ReferenceError: x is not defined\n(4 ms)")).isFalse();
		assertThat(AgentRunner.passed("Printed:\nstart\nError: boom\n(4 ms)")).isFalse();
		assertThat(AgentRunner.passed("Returned: (nothing: end the code with `return value;` to see the result)\n(2 ms)")).isFalse();
		assertThat(AgentRunner.passed("Error: nothing ran, the code argument was empty.")).isFalse();
		assertThat(AgentRunner.passed("Failed on line 7: TypeError")).isFalse();
		assertThat(AgentRunner.passed("Does not load: Unexpected token")).isFalse();
	}

	@Test
	void theLastVerdictCounts() {
		// a printed line that looks like an error does not sink a run that returned
		assertThat(AgentRunner.passed("Printed:\nError handling ok\nReturned: true\n(5 ms)")).isTrue();
	}

	@Test
	void theJsonQuotedTextOfAToolIsRead() {
		// how a tool's String result reaches the runner: as a JSON string
		assertThat(AgentRunner.passed("\"Error on line 1: TypeScript: SyntaxError: Unexpected token, expected \\\";\\\" (2:8)\\n(0 ms)\"")).isFalse();
		assertThat(AgentRunner.passed("\"Printed:\\nok\\nReturned: \\\"Hello World\\\"\\n(1 ms)\"")).isTrue();
		assertThat(AgentRunner.unquote("\"a\\nb \\u00e9\"")).isEqualTo("a\nb é");
	}

	@Test
	void codeTheSandboxCannotRunMayBeAnswered() {
		assertThat(AgentRunner.passed("Cannot run: this sandbox runs only TypeScript/JavaScript, and that is Java.")).isTrue();
	}

	@Test
	void freeTextPasses() {
		assertThat(AgentRunner.passed("Saved tools/currency.ts with convertCurrency")).isTrue();
	}
}
