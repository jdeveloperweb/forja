package dev.forja.secret;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * API keys and tokens, kept out of the YAML files so an agent or a tool can be shared
 * without them. A secret is read from the Forja database first, then from an environment
 * variable of the same name. Templates refer to them as {@code {{secret:NAME}}}.
 */
public class Secrets {

	private static final Pattern REF = Pattern.compile("\\{\\{\\s*secret:([A-Za-z0-9_.-]+)\\s*\\}\\}");

	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

	private final JdbcClient jdbc;

	public Secrets(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The value, or null when neither the database nor the environment has it. */
	public String get(String name) {
		if (name == null || name.isBlank()) {
			return null;
		}
		String stored = this.jdbc.sql("SELECT value FROM forja_secrets WHERE name = ?")
			.param(name)
			.query(String.class)
			.optional()
			.orElse(null);
		return stored != null ? stored : System.getenv(name);
	}

	public void put(String name, String value) {
		if (name == null || !NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("A secret name is made of letters, digits, dots, dashes and underscores");
		}
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("The secret '" + name + "' has no value");
		}
		this.jdbc.sql("INSERT INTO forja_secrets(name, value, updated_at) VALUES (?, ?, ?) "
				+ "ON CONFLICT(name) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at")
			.params(name, value.strip(), System.currentTimeMillis())
			.update();
	}

	public void delete(String name) {
		this.jdbc.sql("DELETE FROM forja_secrets WHERE name = ?").param(name).update();
	}

	/** Names, where each comes from, and the value masked: the real value never leaves the server. */
	public List<Map<String, Object>> list() {
		return this.jdbc.sql("SELECT name, value, updated_at FROM forja_secrets ORDER BY name")
			.query((rs, i) -> {
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("name", rs.getString("name"));
				m.put("masked", mask(rs.getString("value")));
				m.put("updatedAt", rs.getLong("updated_at"));
				return m;
			})
			.list();
	}

	/** Replaces every {@code {{secret:NAME}}}; a missing secret is an error that names it. */
	public String resolve(String template) {
		if (template == null || !template.contains("secret:")) {
			return template;
		}
		Matcher m = REF.matcher(template);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			String value = get(m.group(1));
			if (value == null) {
				throw new IllegalStateException("The secret '" + m.group(1)
						+ "' is not set: add it in Studio > Keys, or as an environment variable");
			}
			m.appendReplacement(out, Matcher.quoteReplacement(value));
		}
		m.appendTail(out);
		return out.toString();
	}

	/** The same text with every secret it uses replaced by its masked form, for showing. */
	public String hide(String template) {
		if (template == null || !template.contains("secret:")) {
			return template;
		}
		return REF.matcher(template).replaceAll(r -> Matcher.quoteReplacement("{{secret:" + r.group(1) + "}}"));
	}

	public static String mask(String value) {
		if (value == null || value.isEmpty()) {
			return "";
		}
		return value.length() <= 8 ? "••••" : value.substring(0, 3) + "…" + value.substring(value.length() - 4);
	}

}
