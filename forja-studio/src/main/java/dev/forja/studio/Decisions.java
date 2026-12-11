package dev.forja.studio;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Who said yes or no to each action that waited for a human, and when: an agent's confirmed tool
 * ({@code confirm}) or a flow's approval step ({@code step}). Shown in the run's trace and in
 * the list of approvals ("Ana approved at 14:02").
 */
public class Decisions {

	private final JdbcClient jdbc;

	public Decisions(JdbcClient jdbc) {
		this.jdbc = jdbc;
		jdbc.sql("""
				CREATE TABLE IF NOT EXISTS forja_decisions (
				  id TEXT PRIMARY KEY,
				  kind TEXT NOT NULL,
				  agent TEXT,
				  subject TEXT,
				  approved INTEGER NOT NULL,
				  by_name TEXT NOT NULL,
				  via TEXT,
				  at INTEGER NOT NULL,
				  comment TEXT)""").update();
		jdbc.sql("CREATE INDEX IF NOT EXISTS forja_decisions_at ON forja_decisions(at)").update();
	}

	/**
	 * @param id the confirmation's or the approval's id, as the trace has it
	 * @param subject the tool (confirm) or the step (step)
	 */
	public record Decision(String id, String kind, String agent, String subject, boolean approved, String by, String via,
			long at, String comment) {
	}

	public Decision record(String id, String kind, String agent, String subject, boolean approved, Principal who,
			String comment) {
		Decision d = new Decision(id, kind, agent, subject, approved, who == null ? "local" : who.name(),
				who == null ? "open" : who.via(), System.currentTimeMillis(), comment == null ? "" : comment);
		this.jdbc.sql("""
				INSERT OR REPLACE INTO forja_decisions(id, kind, agent, subject, approved, by_name, via, at, comment)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
			.params(d.id(), d.kind(), d.agent(), d.subject(), d.approved() ? 1 : 0, d.by(), d.via(), d.at(), d.comment())
			.update();
		return d;
	}

	/** These decisions, by id (the ones not decided yet are left out). */
	public List<Decision> find(List<String> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		List<String> some = ids.size() > 200 ? ids.subList(0, 200) : ids;
		String marks = String.join(", ", some.stream().map(i -> "?").toList());
		return this.jdbc.sql("SELECT " + COLUMNS + " FROM forja_decisions WHERE id IN (" + marks + ")")
			.params(new ArrayList<Object>(some))
			.query(Decisions::map)
			.list();
	}

	/** The latest decisions, newest first. */
	public List<Decision> latest(int limit) {
		return this.jdbc.sql("SELECT " + COLUMNS + " FROM forja_decisions ORDER BY at DESC LIMIT ?")
			.param(Math.max(1, Math.min(limit, 200)))
			.query(Decisions::map)
			.list();
	}

	private static final String COLUMNS = "id, kind, agent, subject, approved, by_name, via, at, comment";

	private static Decision map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Decision(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5) == 1,
				rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9));
	}

}
