package dev.forja.examples.assistant;

import java.util.List;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.tool.Toolset;

/**
 * A toolset is a plain Spring bean: annotate it with {@code @Toolset}, its {@code @Tool}
 * methods with what they do, and any agent can plug it in by name.
 */
@Toolset(name = "notes", description = "Write down and find notes")
public class NotesTools {

	private final JdbcClient jdbc;

	NotesTools(JdbcClient jdbc) {
		this.jdbc = jdbc;
		jdbc.sql("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, created_at TEXT DEFAULT CURRENT_TIMESTAMP)")
			.update();
	}

	@Tool(description = "Save a note")
	public String saveNote(@ToolParam(description = "the content of the note") String text) {
		this.jdbc.sql("INSERT INTO notes(text) VALUES (?)").param(text).update();
		return "Note saved.";
	}

	@Tool(description = "Find notes containing some words. Leave the query empty to list the latest notes.")
	public String findNotes(@ToolParam(description = "words to look for", required = false) String query) {
		List<String> notes = this.jdbc
			.sql("SELECT id || '. ' || text FROM notes WHERE ? IS NULL OR ? = '' OR text LIKE '%' || ? || '%' ORDER BY id DESC LIMIT 10")
			.params(query, query, query)
			.query(String.class)
			.list();
		return notes.isEmpty() ? "No notes found." : String.join("\n", notes);
	}

}
