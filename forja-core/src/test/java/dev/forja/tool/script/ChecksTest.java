package dev.forja.tool.script;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import dev.forja.run.AgentRunner;

class ChecksTest {

	@Test
	void aWrongCheckFailsTheRun() {
		var checks = Checks.of("[{\"case\":\"valid CPF\",\"got\":false,\"expected\":true},{\"case\":\"too short\",\"got\":false,\"expected\":false}]");
		assertThat(checks).hasSize(2);
		String report = Checks.report(checks);
		assertThat(report).contains("Wrong: valid CPF: got false, expected true").contains("Failed: 1 of 2 checks wrong");
		assertThat(AgentRunner.passed("Returned: [...]" + report + "\n(3 ms)")).isFalse();
	}

	@Test
	void rightChecksPass() {
		var checks = Checks.of("{\"sum\":{\"got\":3,\"expected\":3.0},\"list\":{\"got\":[1,{\"a\":1,\"b\":2}],\"expected\":[1,{\"b\":2,\"a\":1}]}}");
		assertThat(checks).hasSize(2).allMatch(Checks.Check::ok);
		assertThat(checks.get(0).label()).isEqualTo("sum");
		String report = Checks.report(checks);
		assertThat(report).contains("Checks: all 2 right.");
		assertThat(AgentRunner.passed("Returned: {...}" + report + "\n(3 ms)")).isTrue();
	}

	@Test
	void noChecksIsJustAValue() {
		assertThat(Checks.of("{\"valid\":true}")).isEmpty();
		assertThat(Checks.of("not json")).isEmpty();
		assertThat(Checks.report(Checks.of("42"))).isEmpty();
	}

	@Test
	void textsMustMatchExactly() {
		assertThat(Checks.of("[{\"got\":\"Olá\",\"expected\":\"Ola\"}]").get(0).ok()).isFalse();
	}

}
