package dev.forja.run;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.ai.content.Media;

import dev.forja.spec.AgentSpec;

/**
 * What a single run knows about itself, shared by its tools and interceptors.
 *
 * @param toolBlocks for each tool name, the workbench block it comes from:
 * {@code tools:<toolset>}, {@code mcp:<server>}, {@code memory}, {@code knowledge},
 * {@code vision}, {@code builtin}
 */
public record RunState(String runId, String sessionId, AgentSpec spec, String model, Map<String, String> toolBlocks,
		List<Media> images, Map<String, Integer> callCounts, AtomicInteger modelCalls) {

	public RunState(String runId, String sessionId, AgentSpec spec, String model, Map<String, String> toolBlocks,
			List<Media> images) {
		this(runId, sessionId, spec, model, toolBlocks, List.copyOf(images), new ConcurrentHashMap<>(),
				new AtomicInteger());
	}

	public Set<String> toolNames() {
		return this.toolBlocks.keySet();
	}

}
