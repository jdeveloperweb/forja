package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class HealthTest {

	private static RunStore.RunRecord run(String agent, String status, long ms, int repairs, String error, String source) {
		return new RunStore.RunRecord("id" + Math.random(), agent, null, "m", "in", "out", status, 0, ms, 0, 0, 0, 1, ms, 1,
				0, repairs, error, source);
	}

	@Test
	void namesWhoFailsAndWhy() {
		List<RunStore.RunRecord> runs = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			runs.add(run("coder", i < 3 ? "failed" : "completed", 1000L * (i + 1), 1, i < 3 ? "Answered 3 times without calling runCode" : null,
					"studio"));
		}
		for (int i = 0; i < 4; i++) {
			runs.add(run("assistant", "completed", 500, 0, null, "openai-api"));
		}
		List<Health.AgentHealth> health = Health.of(runs, Map.of("assistant", 0.42));
		assertThat(health.get(0).agent()).isEqualTo("coder");
		assertThat(health.get(0).failRate()).isEqualTo(0.5);
		assertThat(health.get(0).topErrors().get(0)).containsEntry("count", 3L);
		assertThat(health.get(0).verdict()).startsWith("fails often");
		assertThat(health.get(1).verdict()).isEqualTo("healthy");
		assertThat(health.get(1).spentUsd()).isEqualTo(0.42);
		assertThat(health.get(1).bySource()).containsEntry("openai-api", 4);

		String prom = Health.prometheus(health);
		assertThat(prom).contains("# TYPE forja_agent_runs gauge", "forja_agent_runs{agent=\"coder\"} 6",
				"forja_agent_failed_runs{agent=\"coder\"} 3", "forja_agent_spent_usd{agent=\"assistant\"} 0.42");
	}

}
