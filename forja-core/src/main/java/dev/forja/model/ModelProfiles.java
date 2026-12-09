package dev.forja.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.json.JsonMapper;

/**
 * Settings that belong to a model, not to an agent: its context window, its default temperature,
 * how long Ollama keeps it loaded. Every agent on that model gets the same window, so Ollama
 * never reloads the model because two agents asked for different sizes.
 */
public class ModelProfiles {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String NS = "model-profile";

	private final JdbcClient jdbc;

	private final Map<String, Profile> cache = new ConcurrentHashMap<>();

	private volatile boolean loaded;

	/**
	 * @param contextWindow tokens of context for every agent on this model
	 * @param temperature used by agents that do not set their own
	 * @param keepAlive how long Ollama keeps the model in memory after a call (e.g. 30m, 24h)
	 * @param notes what this model is good or bad at, for whoever picks it
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Profile(Integer contextWindow, Double temperature, String keepAlive, String notes) {

		public Profile {
			contextWindow = contextWindow == null || contextWindow < 1024 ? null : contextWindow;
			keepAlive = keepAlive == null || keepAlive.isBlank() ? null : keepAlive.strip();
			notes = notes == null || notes.isBlank() ? null : notes.strip();
		}

		boolean isEmpty() {
			return this.contextWindow == null && this.temperature == null && this.keepAlive == null && this.notes == null;
		}

	}

	public ModelProfiles(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Map<String, Profile> all() {
		load();
		return new LinkedHashMap<>(new java.util.TreeMap<>(this.cache));
	}

	public Optional<Profile> find(String model) {
		if (model == null) {
			return Optional.empty();
		}
		load();
		return Optional.ofNullable(this.cache.get(model));
	}

	public void save(String model, Profile profile) {
		if (profile == null || profile.isEmpty()) {
			this.jdbc.sql("DELETE FROM forja_kv WHERE ns = ? AND key = ?").params(NS, model).update();
			this.cache.remove(model);
			return;
		}
		this.jdbc.sql("INSERT OR REPLACE INTO forja_kv(ns, key, value, updated_at) VALUES (?, ?, ?, ?)")
			.params(NS, model, JSON.writeValueAsString(profile), System.currentTimeMillis())
			.update();
		this.cache.put(model, profile);
	}

	/** The context window to use: the model's, when it has one, else what the agent asked for. */
	public int contextWindow(String model, int asked) {
		return find(model).map(Profile::contextWindow).orElse(asked);
	}

	private void load() {
		if (this.loaded) {
			return;
		}
		synchronized (this) {
			if (this.loaded) {
				return;
			}
			this.jdbc.sql("SELECT key, value FROM forja_kv WHERE ns = ?")
				.param(NS)
				.query((rs, i) -> Map.entry(rs.getString("key"), rs.getString("value")))
				.list()
				.forEach(e -> {
					try {
						this.cache.put(e.getKey(), JSON.readValue(e.getValue(), Profile.class));
					}
					catch (RuntimeException ex) {
						// a broken row is skipped, not fatal
					}
				});
			this.loaded = true;
		}
	}

}
