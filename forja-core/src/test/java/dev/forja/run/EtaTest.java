package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.forja.config.ForjaDatabase;

class EtaTest {

	@TempDir
	Path dir;

	private static RunStore.RunRecord run(String id, String agent, String model, String status, long startedAt, long ms,
			long ttft) {
		return new RunStore.RunRecord(id, agent, null, model, "in", "out", status, startedAt, ms, ttft, 0, 0, 1, ms, 0, 0,
				0, null, "studio");
	}

	@Test
	void noForecastWithTooFewRuns() {
		assertThat(Eta.of(List.of())).isEmpty();
		assertThat(Eta.of(List.of(run("a", "coder", "m", "completed", 0, 90_000, 0)))).isEmpty();
		// failed runs do not count
		assertThat(Eta.of(List.of(run("a", "coder", "m", "completed", 0, 90_000, 0),
				run("b", "coder", "m", "failed", 0, 400_000, 0)))).isEmpty();
	}

	@Test
	void typicalAndSlowRun() {
		List<RunStore.RunRecord> runs = List.of(run("1", "coder", "m", "completed", 0, 100_000, 30_000),
				run("2", "coder", "m", "completed", 0, 80_000, 20_000), run("3", "coder", "m", "completed", 0, 120_000, 0),
				run("4", "coder", "m", "completed", 0, 300_000, 40_000));
		Eta eta = Eta.of(runs).orElseThrow();
		assertThat(eta.runs()).isEqualTo(4);
		assertThat(eta.p50Ms()).isEqualTo(100_000);
		assertThat(eta.p90Ms()).isEqualTo(300_000);
		assertThat(eta.ttftP50Ms()).isEqualTo(30_000);
	}

	@Test
	void storeKeepsAgentAndModelApartAndOnlyTheLatest() {
		RunStore store = new RunStore(new ForjaDatabase(this.dir.resolve("data")).jdbc());
		for (int i = 0; i < 25; i++) {
			// older runs were slow; the latest 20 take 10 s each
			store.save(run("q" + i, "coder", "qwen", "completed", i, i < 5 ? 500_000 : 10_000, 0), List.of());
		}
		store.save(run("x1", "coder", "llama", "completed", 100, 99_000, 0), List.of());
		store.save(run("x2", "helper", "qwen", "completed", 100, 99_000, 0), List.of());
		store.save(run("x3", "coder", "qwen", "failed", 100, 99_000, 0), List.of());

		List<RunStore.RunRecord> recent = store.recentCompleted("coder", "qwen", Eta.WINDOW);
		assertThat(recent).hasSize(20).allMatch(r -> r.durationMs() == 10_000);
		assertThat(Eta.of(recent).orElseThrow().p50Ms()).isEqualTo(10_000);
		assertThat(store.recentCompleted("coder", "llama", Eta.WINDOW)).hasSize(1);
	}

}
