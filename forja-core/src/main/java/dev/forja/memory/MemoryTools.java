package dev.forja.memory;

import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Long-term memory, as tools: the agent decides what is worth keeping.
 */
public class MemoryTools {

	private final MemoryStore store;

	private final String agent;

	private final String source;

	private final EmbeddingModel embedding;

	public MemoryTools(MemoryStore store, String agent, String source, EmbeddingModel embedding) {
		this.store = store;
		this.agent = agent;
		this.source = source;
		this.embedding = embedding;
	}

	@Tool(description = "Save a lasting fact about the user or their life to long-term memory, like a preference, a person, a date or a decision. One short sentence per fact.")
	public String remember(@ToolParam(description = "the fact, as one short self-contained sentence") String fact) {
		this.store.save(this.agent, fact.strip(), this.source, this.embedding);
		return "Saved to memory: " + fact.strip();
	}

	@Tool(description = "Search long-term memory for facts saved in earlier conversations")
	public String recall(@ToolParam(description = "what to look for") String query) {
		List<MemoryStore.Memory> found = this.store.search(this.agent, query, 5, this.embedding);
		if (found.isEmpty()) {
			return "Nothing in memory about: " + query;
		}
		StringBuilder out = new StringBuilder();
		found.forEach(m -> out.append("- ").append(m.text()).append('\n'));
		return out.toString().strip();
	}

}
