package dev.forja.spec;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Every saved version of every agent, and which one is in production.
 * <p>
 * The file in {@code agents/} is the draft: the Studio, the Playground and the Crivo use it.
 * Once a version is published, the APIs (OpenAI, Anthropic, /ask, triggers) answer with that
 * version, so editing the draft never changes what clients get until it is published again.
 */
public class AgentVersions {

	private final JdbcClient jdbc;

	private final AgentSpecStore specs;

	public AgentVersions(JdbcClient jdbc, AgentSpecStore specs) {
		this.jdbc = jdbc;
		this.specs = specs;
	}

	public record Version(String agent, int version, long savedAt, String note, boolean published, String yaml) {
	}

	/** Keeps a new version when the YAML changed since the last one. */
	public synchronized Version record(String agent, String yaml) {
		Optional<Version> last = latest(agent);
		if (last.isPresent() && last.get().yaml().equals(yaml)) {
			return last.get();
		}
		int next = last.map(v -> v.version() + 1).orElse(1);
		this.jdbc.sql("INSERT INTO forja_agent_versions(agent, version, yaml, saved_at, published) VALUES (?, ?, ?, ?, 0)")
			.params(agent, next, yaml, System.currentTimeMillis())
			.update();
		return get(agent, next).orElseThrow();
	}

	public List<Version> list(String agent) {
		return this.jdbc.sql("SELECT * FROM forja_agent_versions WHERE agent = ? ORDER BY version DESC")
			.param(agent)
			.query(AgentVersions::map)
			.list();
	}

	public Optional<Version> get(String agent, int version) {
		return this.jdbc.sql("SELECT * FROM forja_agent_versions WHERE agent = ? AND version = ?")
			.params(agent, version)
			.query(AgentVersions::map)
			.optional();
	}

	public Optional<Version> latest(String agent) {
		return this.jdbc.sql("SELECT * FROM forja_agent_versions WHERE agent = ? ORDER BY version DESC LIMIT 1")
			.param(agent)
			.query(AgentVersions::map)
			.optional();
	}

	public Optional<Version> published(String agent) {
		return this.jdbc.sql("SELECT * FROM forja_agent_versions WHERE agent = ? AND published = 1")
			.param(agent)
			.query(AgentVersions::map)
			.optional();
	}

	/** The spec clients get: the published version, or the draft when none was published. */
	public AgentSpec forClients(String agent) {
		return published(agent).map(v -> this.specs.parse(v.yaml())).orElseGet(() -> this.specs.get(agent));
	}

	/** Puts a version in production (the current draft when version is null), with a note. */
	public synchronized Version publish(String agent, Integer version, String note) {
		Version v;
		if (version == null) {
			v = record(agent, this.specs.toYaml(this.specs.get(agent)));
		}
		else {
			v = get(agent, version).orElseThrow(() -> new IllegalArgumentException("No version " + version + " of " + agent));
		}
		this.jdbc.sql("UPDATE forja_agent_versions SET published = 0 WHERE agent = ?").param(agent).update();
		this.jdbc.sql("UPDATE forja_agent_versions SET published = 1, note = COALESCE(?, note) WHERE agent = ? AND version = ?")
			.params(note == null || note.isBlank() ? null : note, agent, v.version())
			.update();
		return get(agent, v.version()).orElseThrow();
	}

	/** Takes the agent out of production: clients get the draft again. */
	public void unpublish(String agent) {
		this.jdbc.sql("UPDATE forja_agent_versions SET published = 0 WHERE agent = ?").param(agent).update();
	}

	/** Brings an old version back as the draft (it becomes a new version). */
	public Version restore(String agent, int version) {
		Version v = get(agent, version).orElseThrow(() -> new IllegalArgumentException("No version " + version + " of " + agent));
		this.specs.save(this.specs.parse(v.yaml()));
		return latest(agent).orElseThrow();
	}

	private static Version map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Version(rs.getString("agent"), rs.getInt("version"), rs.getLong("saved_at"), rs.getString("note"),
				rs.getInt("published") == 1, rs.getString("yaml"));
	}

}
