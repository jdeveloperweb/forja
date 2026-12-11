package dev.forja.run;

import java.util.List;
import java.util.Optional;

/**
 * How long a run of an agent on a model usually takes, read from its last good runs: the
 * Playground shows it while the person waits ("usually takes ~1 min 40 s").
 *
 * @param runs how many runs the numbers come from
 * @param p50Ms the typical run
 * @param p90Ms a slow run: past it, the run is taking longer than usual
 * @param ttftP50Ms the typical wait for the first word (0 when no run wrote one)
 */
public record Eta(int runs, long p50Ms, long p90Ms, long ttftP50Ms) {

	/** Runs looked at: recent enough to follow a new model profile or a changed prompt. */
	public static final int WINDOW = 20;

	/** Fewer good runs than this say too little: no forecast. */
	public static final int MIN_RUNS = 2;

	public static Optional<Eta> of(List<RunStore.RunRecord> runs) {
		List<Long> durations = runs.stream()
			.filter(r -> "completed".equals(r.status()) && r.durationMs() > 0)
			.map(RunStore.RunRecord::durationMs)
			.sorted()
			.toList();
		if (durations.size() < MIN_RUNS) {
			return Optional.empty();
		}
		List<Long> ttft = runs.stream()
			.filter(r -> "completed".equals(r.status()))
			.map(RunStore.RunRecord::ttftMs)
			.filter(t -> t > 0)
			.sorted()
			.toList();
		return Optional.of(new Eta(durations.size(), percentile(durations, 50), percentile(durations, 90),
				percentile(ttft, 50)));
	}

	static long percentile(List<Long> sorted, int p) {
		if (sorted.isEmpty()) {
			return 0;
		}
		int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
		return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
	}

}
