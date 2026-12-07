package dev.forja.memory;

import java.util.Comparator;
import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Long-term memory: facts an agent decided to keep, per agent, searchable by meaning
 * when an embedding model is set, by words otherwise.
 */
public class MemoryStore {

	private final JdbcClient jdbc;

	public MemoryStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Memory save(String agent, String text, String source, EmbeddingModel embedding) {
		String vector = embedding == null ? null : Vectors.encode(embedding.embed(text));
		long now = System.currentTimeMillis();
		this.jdbc.sql("INSERT INTO forja_memories(agent, text, source, created_at, embedding) VALUES (?, ?, ?, ?, ?)")
			.params(agent, text, source, now, vector)
			.update();
		Long id = this.jdbc.sql("SELECT last_insert_rowid()").query(Long.class).single();
		return new Memory(id, agent, text, source, now, 1);
	}

	public List<Memory> list(String agent) {
		return this.jdbc.sql("SELECT id, agent, text, source, created_at FROM forja_memories WHERE agent = ? ORDER BY id DESC")
			.param(agent)
			.query((rs, i) -> new Memory(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
					rs.getLong(5), 0))
			.list();
	}

	public List<Memory> search(String agent, String query, int limit, EmbeddingModel embedding) {
		if (limit <= 0) {
			return List.of();
		}
		float[] q = embedding == null ? null : embedding.embed(query);
		return this.jdbc.sql("SELECT id, agent, text, source, created_at, embedding FROM forja_memories WHERE agent = ?")
			.param(agent)
			.query((rs, i) -> {
				String text = rs.getString(3);
				float[] v = Vectors.decode(rs.getString(6));
				double score = q != null && v != null ? Vectors.cosine(q, v) : Vectors.keywords(query, text);
				return new Memory(rs.getLong(1), rs.getString(2), text, rs.getString(4), rs.getLong(5), score);
			})
			.list()
			.stream()
			.filter(m -> m.score() > (q != null ? 0.45 : 0.2))
			.sorted(Comparator.comparingDouble(Memory::score).reversed())
			.limit(limit)
			.toList();
	}

	public void update(long id, String text) {
		this.jdbc.sql("UPDATE forja_memories SET text = ?, embedding = NULL WHERE id = ?").params(text, id).update();
	}

	public void delete(long id) {
		this.jdbc.sql("DELETE FROM forja_memories WHERE id = ?").param(id).update();
	}

	public int clear(String agent) {
		return agent == null ? this.jdbc.sql("DELETE FROM forja_memories").update()
				: this.jdbc.sql("DELETE FROM forja_memories WHERE agent = ?").param(agent).update();
	}

	public record Memory(long id, String agent, String text, String source, long createdAt, double score) {
	}

}
