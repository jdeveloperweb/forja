package dev.forja.knowledge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.memory.Vectors;

/**
 * Knowledge bases: documents split into chunks, embedded once, searched by the agent
 * through a tool. Retrieval as a tool, not as a prompt stuffer: the model asks only when
 * it needs to, which keeps the small context windows of local models free.
 */
public class KnowledgeStore {

	private static final int CHUNK = 900;

	private static final int OVERLAP = 150;

	private final JdbcClient jdbc;

	public KnowledgeStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public int ingest(String base, String document, String text, EmbeddingModel embedding) {
		delete(base, document);
		List<String> chunks = chunk(text);
		long now = System.currentTimeMillis();
		for (int i = 0; i < chunks.size(); i++) {
			String chunk = chunks.get(i);
			String vector = embedding == null ? null : Vectors.encode(embedding.embed(document + "\n" + chunk));
			this.jdbc.sql("INSERT INTO forja_knowledge(base, document, chunk, text, embedding, created_at) VALUES (?, ?, ?, ?, ?, ?)")
				.params(base, document, i, chunk, vector, now)
				.update();
		}
		return chunks.size();
	}

	public List<Hit> search(String base, String query, int limit, EmbeddingModel embedding) {
		float[] q = embedding == null ? null : embedding.embed(query);
		return this.jdbc.sql("SELECT document, chunk, text, embedding FROM forja_knowledge WHERE base = ?")
			.param(base)
			.query((rs, i) -> {
				float[] v = Vectors.decode(rs.getString(4));
				String text = rs.getString(3);
				double score = q != null && v != null ? Vectors.cosine(q, v) : Vectors.keywords(query, text);
				return new Hit(base, rs.getString(1), rs.getInt(2), text, score);
			})
			.list()
			.stream()
			.sorted(Comparator.comparingDouble(Hit::score).reversed())
			.limit(limit)
			.toList();
	}

	public List<Base> bases() {
		return this.jdbc.sql("SELECT base, COUNT(DISTINCT document), COUNT(*), SUM(LENGTH(text)) FROM forja_knowledge GROUP BY base ORDER BY base")
			.query((rs, i) -> new Base(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getLong(4)))
			.list();
	}

	public List<Document> documents(String base) {
		return this.jdbc.sql("SELECT document, COUNT(*), SUM(LENGTH(text)), MAX(created_at) FROM forja_knowledge WHERE base = ? GROUP BY document ORDER BY document")
			.param(base)
			.query((rs, i) -> new Document(rs.getString(1), rs.getInt(2), rs.getLong(3), rs.getLong(4)))
			.list();
	}

	public void delete(String base, String document) {
		this.jdbc.sql("DELETE FROM forja_knowledge WHERE base = ? AND document = ?").params(base, document).update();
	}

	public int clear(String base) {
		return base == null ? this.jdbc.sql("DELETE FROM forja_knowledge").update()
				: this.jdbc.sql("DELETE FROM forja_knowledge WHERE base = ?").param(base).update();
	}

	/** Splits on paragraphs, packing them into chunks of about {@value #CHUNK} characters. */
	static List<String> chunk(String text) {
		List<String> chunks = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		for (String paragraph : text.replace("\r", "").split("\n\\s*\n")) {
			String p = paragraph.strip();
			if (p.isEmpty()) {
				continue;
			}
			if (current.length() + p.length() > CHUNK && current.length() > 0) {
				chunks.add(current.toString());
				String tail = current.length() > OVERLAP ? current.substring(current.length() - OVERLAP) : "";
				current = new StringBuilder(tail);
			}
			while (p.length() > CHUNK) {
				chunks.add(p.substring(0, CHUNK));
				p = p.substring(CHUNK - OVERLAP);
			}
			if (current.length() > 0) {
				current.append("\n\n");
			}
			current.append(p);
		}
		if (!current.toString().isBlank()) {
			chunks.add(current.toString());
		}
		return chunks;
	}

	public record Hit(String base, String document, int chunk, String text, double score) {
	}

	public record Base(String name, int documents, int chunks, long characters) {
	}

	public record Document(String name, int chunks, long characters, long createdAt) {
	}

}
