package dev.forja.studio;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The audit trail: who did what, when, to what. Changes made through the Studio API are written
 * here by the {@link StudioGuard} after they succeed ({@link #describe}); sign-ins, people and
 * approvals are written where they happen. Values of keys and passwords never are.
 *
 * <p>Actors: a user name; {@code admin} with {@code via=password} for the master password;
 * {@code api} for the client key and the OpenAI/Anthropic-compatible APIs; {@code trigger:<name>}
 * for a webhook or a schedule; {@code local} for a Studio with no login.
 */
public class Audit {

	/** Old events go once there are more than this. */
	static final int KEEP = 200_000;

	private final JdbcClient jdbc;

	private final AtomicInteger writes = new AtomicInteger();

	/** The current version of an agent, to say "edited agent coder (v7)". */
	private volatile Function<String, Integer> latestVersion = a -> null;

	private volatile Function<String, Integer> publishedVersion = a -> null;

	public Audit(JdbcClient jdbc) {
		this.jdbc = jdbc;
		jdbc.sql("""
				CREATE TABLE IF NOT EXISTS forja_audit (
				  id INTEGER PRIMARY KEY AUTOINCREMENT,
				  at INTEGER NOT NULL,
				  actor TEXT NOT NULL,
				  via TEXT,
				  action TEXT NOT NULL,
				  target TEXT,
				  detail TEXT,
				  ip TEXT)""").update();
		jdbc.sql("CREATE INDEX IF NOT EXISTS forja_audit_at ON forja_audit(at)").update();
		jdbc.sql("CREATE INDEX IF NOT EXISTS forja_audit_actor ON forja_audit(actor, at)").update();
	}

	void versions(Function<String, Integer> latest, Function<String, Integer> published) {
		this.latestVersion = latest;
		this.publishedVersion = published;
	}

	public record Event(long id, long at, String actor, String via, String action, String target, String detail,
			String summary, String ip) {
	}

	public record Page(List<Event> items, long total, int page, int size, List<String> actors) {
	}

	/** What a request did, before the version numbers are filled in. */
	record Entry(String action, String target, String detail) {
	}

	public void record(Principal who, String action, String target, String detail, String ip) {
		record(who == null ? "local" : who.name(), who == null ? "open" : who.via(), action, target, detail, ip);
	}

	public void record(String actor, String via, String action, String target, String detail, String ip) {
		this.jdbc.sql("INSERT INTO forja_audit(at, actor, via, action, target, detail, ip) VALUES (?, ?, ?, ?, ?, ?, ?)")
			.params(System.currentTimeMillis(), clip(actor, 80), via, action, clip(target, 200), clip(detail, 300), ip)
			.update();
		if (this.writes.incrementAndGet() % 500 == 0) {
			this.jdbc.sql("DELETE FROM forja_audit WHERE id <= (SELECT MAX(id) FROM forja_audit) - ?").param(KEEP).update();
		}
	}

	/**
	 * The newest events first, a page at a time. Every filter is skipped when blank: {@code actor}
	 * exactly, {@code actions} as a comma-separated list of actions or their prefixes
	 * ({@code agent} takes {@code agent.saved}, {@code agent.published}…), {@code target} anywhere
	 * in the target.
	 */
	public Page list(String actor, String actions, String target, int page, int size) {
		StringBuilder where = new StringBuilder(" WHERE 1 = 1");
		List<Object> params = new ArrayList<>();
		if (actor != null && !actor.isBlank()) {
			where.append(" AND actor = ?");
			params.add(actor.strip());
		}
		if (actions != null && !actions.isBlank()) {
			List<String> or = new ArrayList<>();
			for (String a : actions.split(",")) {
				if (!a.isBlank()) {
					or.add("action = ? OR action LIKE ?");
					params.add(a.strip());
					params.add(a.strip() + ".%");
				}
			}
			if (!or.isEmpty()) {
				where.append(" AND (").append(String.join(" OR ", or)).append(")");
			}
		}
		if (target != null && !target.isBlank()) {
			where.append(" AND (target LIKE ? OR detail LIKE ?)");
			params.add("%" + target.strip() + "%");
			params.add("%" + target.strip() + "%");
		}
		long total = this.jdbc.sql("SELECT COUNT(*) FROM forja_audit" + where).params(params).query(Long.class).single();
		int s = Math.max(1, Math.min(size, 200));
		int p = Math.max(0, page);
		List<Object> paged = new ArrayList<>(params);
		paged.add(s);
		paged.add((long) p * s);
		List<Event> items = this.jdbc
			.sql("SELECT id, at, actor, via, action, target, detail, ip FROM forja_audit" + where + " ORDER BY id DESC LIMIT ? OFFSET ?")
			.params(paged)
			.query((rs, i) -> new Event(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
					rs.getString(6), rs.getString(7), summary(rs.getString(5), rs.getString(6), rs.getString(7)), rs.getString(8)))
			.list();
		List<String> actors = this.jdbc.sql("SELECT DISTINCT actor FROM forja_audit ORDER BY actor").query(String.class).list();
		return new Page(items, total, p, s, actors);
	}

	// ---- what a request did ----

	private record Route(String methods, Pattern path, Function<Matcher, Entry> entry) {
	}

	private static Route route(String methods, String path, Function<Matcher, Entry> entry) {
		return new Route(methods, Pattern.compile(path), entry);
	}

	private static Function<Matcher, Entry> on(String action) {
		return m -> new Entry(action, m.groupCount() >= 1 ? decode(m.group(1)) : "", null);
	}

	/** The changes worth a line; reads, previews and tests are not. Paths under /forja/api. */
	private static final List<Route> ROUTES = List.of(
			route("PUT", "/agents/([^/]+)", on("agent.saved")),
			route("DELETE", "/agents/([^/]+)", on("agent.deleted")),
			route("POST", "/agents/([^/]+)/publish", on("agent.published")),
			route("POST", "/agents/([^/]+)/unpublish", on("agent.unpublished")),
			route("POST", "/agents/([^/]+)/versions/(\\d+)/restore",
					m -> new Entry("agent.restored", decode(m.group(1)), "v" + m.group(2))),
			route("POST", "/agents/([^/]+)/ask", on("run.agent")),
			route("DELETE", "/agents/([^/]+)/sessions/[^/]+", on("session.forgotten")),
			route("POST", "/agents/([^/]+)/memories", on("memory.changed")),
			route("PUT DELETE", "/memories/([^/]+)", m -> new Entry("memory.changed", "#" + decode(m.group(1)), null)),
			route("POST", "/knowledge/([^/]+)", on("knowledge.changed")),
			route("DELETE", "/knowledge/([^/]+)/([^/]+)", m -> new Entry("knowledge.changed", decode(m.group(1)), decode(m.group(2)))),
			route("PUT", "/flows/([^/]+)", on("flow.saved")),
			route("DELETE", "/flows/([^/]+)", on("flow.deleted")),
			route("PUT", "/tools/([^/]+)", on("tool.saved")),
			route("DELETE", "/tools/([^/]+)", on("tool.deleted")),
			route("POST", "/tools/call/([^/]+)", on("tool.called")),
			route("PUT", "/scripts/([^/]+)", on("script.saved")),
			route("DELETE", "/scripts/([^/]+)", on("script.deleted")),
			route("PUT", "/triggers/([^/]+)", on("trigger.saved")),
			route("DELETE", "/triggers/([^/]+)", on("trigger.deleted")),
			route("POST", "/triggers/([^/]+)/run", on("trigger.fired")),
			route("PUT", "/secrets/([^/]+)", on("secret.changed")),
			route("DELETE", "/secrets/([^/]+)", on("secret.deleted")),
			route("PUT", "/providers/([^/]+)", on("provider.changed")),
			route("DELETE", "/providers/([^/]+)", on("provider.deleted")),
			route("PUT", "/model-profiles/([^/]+)", on("profile.changed")),
			route("POST", "/runs/([^/]+)/cancel", on("run.cancelled")),
			route("PUT", "/crivo/([^/]+)", on("crivo.saved")),
			route("POST", "/crivo/([^/]+)/(run|check)", on("crivo.ran")),
			route("POST", "/crivo/([^/]+)/cases", on("crivo.case")),
			route("DELETE", "/data/([^/]+)", on("data.cleared")));

	private static final Pattern JSON_AGENT = Pattern.compile("\"agent\"\\s*:\\s*\"([^\"]{1,120})\"");

	private static final Pattern JSON_FLOW = Pattern.compile("\"flow\"\\s*:\\s*\"([^\"]{1,120})\"");

	private static final Pattern JSON_MODEL = Pattern.compile("\"model\"\\s*:\\s*\"([^\"]{1,160})\"");

	/**
	 * What a request that succeeded changed, or {@code null} when it changed nothing worth a line.
	 *
	 * @param uri the path without the context path
	 * @param query the request's parameters ({@code apply}, {@code agent})
	 * @param body the start of the request body, for the routes that name their target in it
	 */
	Entry describe(String method, String uri, Map<String, String[]> query, String body) {
		if (uri.startsWith("/forja/v1/") || uri.startsWith("/forja/anthropic/v1/")) {
			if (!method.equals("POST")) {
				return null;
			}
			String model = find(JSON_MODEL, body);
			return new Entry("run.api", model == null ? "" : model, uri.startsWith("/forja/v1/") ? "OpenAI API" : "Anthropic API");
		}
		if (uri.startsWith("/forja/hooks/")) {
			return new Entry("trigger.fired", decode(uri.substring("/forja/hooks/".length())), "webhook");
		}
		if (!uri.startsWith("/forja/api/")) {
			return null;
		}
		String path = uri.substring("/forja/api".length());
		if (method.equals("POST") && path.equals("/run")) {
			String flow = find(JSON_FLOW, body);
			if (flow != null) {
				return new Entry("run.flow", flow, null);
			}
			String agent = find(JSON_AGENT, body);
			String model = find(JSON_MODEL, body);
			return new Entry("run.agent", agent == null ? "" : agent, model == null ? null : "model " + model);
		}
		if (method.equals("POST") && (path.equals("/bundle") || path.equals("/bundle/from-url"))) {
			String[] apply = query.get("apply");
			return apply != null && apply.length > 0 && apply[0].equals("true")
					? new Entry("bundle.imported", path.endsWith("from-url") ? "link" : "zip", null) : null;
		}
		for (Route r : ROUTES) {
			if (!(" " + r.methods() + " ").contains(" " + method + " ")) {
				continue;
			}
			Matcher m = r.path().matcher(path);
			if (m.matches()) {
				Entry e = r.entry().apply(m);
				if (e.action().equals("data.cleared")) {
					String[] agent = query.get("agent");
					return new Entry(e.action(), e.target(), agent != null && agent.length > 0 ? agent[0] : null);
				}
				return withVersion(e);
			}
		}
		return null;
	}

	private Entry withVersion(Entry e) {
		Integer v = switch (e.action()) {
			case "agent.saved" -> safe(this.latestVersion, e.target());
			case "agent.published" -> safe(this.publishedVersion, e.target());
			default -> null;
		};
		return v == null ? e : new Entry(e.action(), e.target(), "v" + v);
	}

	private static Integer safe(Function<String, Integer> f, String agent) {
		try {
			return f.apply(agent);
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** One plain English line, for whoever reads the API; the Studio writes its own in each language. */
	static String summary(String action, String target, String detail) {
		String t = target == null ? "" : target;
		String d = detail == null || detail.isBlank() ? "" : " (" + detail + ")";
		String verb = switch (action) {
			case "agent.saved" -> "edited agent";
			case "agent.deleted" -> "deleted agent";
			case "agent.published" -> "published agent";
			case "agent.unpublished" -> "took out of production agent";
			case "agent.restored" -> "restored agent";
			case "flow.saved" -> "edited flow";
			case "flow.deleted" -> "deleted flow";
			case "tool.saved" -> "edited tool";
			case "tool.deleted" -> "deleted tool";
			case "tool.called" -> "called tool";
			case "script.saved" -> "edited TypeScript tool";
			case "script.deleted" -> "deleted TypeScript tool";
			case "trigger.saved" -> "saved trigger";
			case "trigger.deleted" -> "deleted trigger";
			case "trigger.fired" -> "fired trigger";
			case "secret.changed" -> "changed key";
			case "secret.deleted" -> "deleted key";
			case "provider.changed" -> "changed provider";
			case "provider.deleted" -> "removed provider";
			case "profile.changed" -> "tuned model";
			case "run.agent" -> "ran agent";
			case "run.flow" -> "ran flow";
			case "run.api" -> "called through the API";
			case "run.cancelled" -> "cancelled run";
			case "crivo.saved" -> "edited the Crivo cases of";
			case "crivo.ran" -> "ran the Crivo on";
			case "crivo.case" -> "added a Crivo case to";
			case "memory.changed" -> "changed the memory of";
			case "knowledge.changed" -> "changed knowledge base";
			case "session.forgotten" -> "forgot a conversation of";
			case "data.cleared" -> "cleared";
			case "bundle.imported" -> "imported a bundle from a";
			case "confirm.approved" -> "approved the action";
			case "confirm.declined" -> "declined the action";
			case "step.approved" -> "approved the flow step";
			case "step.rejected" -> "stopped the flow at step";
			case "user.created" -> "created user";
			case "user.role" -> "changed the role of";
			case "user.deactivated" -> "deactivated user";
			case "user.activated" -> "reactivated user";
			case "user.reset" -> "reset the password of";
			case "password.changed" -> "changed their own password";
			case "login" -> "signed in";
			case "login.failed" -> "failed to sign in";
			case "logout" -> "signed out";
			default -> action;
		};
		return (verb + " " + t).strip() + d;
	}

	private static String find(Pattern p, String body) {
		if (body == null) {
			return null;
		}
		Matcher m = p.matcher(body);
		return m.find() ? m.group(1) : null;
	}

	private static String decode(String s) {
		try {
			return URLDecoder.decode(s, StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException ex) {
			return s;
		}
	}

	private static String clip(String s, int n) {
		return s == null || s.length() <= n ? s : s.substring(0, n);
	}

}
