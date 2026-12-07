package dev.forja.knowledge;

import java.util.Comparator;
import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/** Knowledge bases, as a search tool. */
public class KnowledgeTools {

	private final KnowledgeStore store;

	private final List<String> bases;

	private final EmbeddingModel embedding;

	public KnowledgeTools(KnowledgeStore store, List<String> bases, EmbeddingModel embedding) {
		this.store = store;
		this.bases = bases;
		this.embedding = embedding;
	}

	@Tool(description = "Search the knowledge base (documents the user uploaded) and get the most relevant passages with their source")
	public String searchKnowledge(@ToolParam(description = "what to look for, in a few words") String query) {
		List<KnowledgeStore.Hit> hits = this.bases.stream()
			.flatMap(b -> this.store.search(b, query, 3, this.embedding).stream())
			.sorted(Comparator.comparingDouble(KnowledgeStore.Hit::score).reversed())
			.limit(3)
			.toList();
		if (hits.isEmpty()) {
			return "Nothing in the knowledge base about: " + query;
		}
		StringBuilder out = new StringBuilder();
		for (KnowledgeStore.Hit h : hits) {
			out.append("[").append(h.document()).append(" #").append(h.chunk() + 1).append("]\n")
				.append(h.text()).append("\n\n");
		}
		return out.toString().strip();
	}

}
