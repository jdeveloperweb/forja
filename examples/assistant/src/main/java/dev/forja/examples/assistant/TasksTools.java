package dev.forja.examples.assistant;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.tool.Toolset;
import dev.forja.tool.builtin.ClockTools;

@Toolset(name = "tasks", description = "A to-do list")
public class TasksTools {

	private final JdbcClient jdbc;

	private final ZoneId zone;

	TasksTools(JdbcClient jdbc, ZoneId forjaZone) {
		this.jdbc = jdbc;
		this.zone = forjaZone;
		jdbc.sql("CREATE TABLE IF NOT EXISTS tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, due TEXT, done INTEGER DEFAULT 0)")
			.update();
	}

	@Tool(description = "Add a task to the to-do list")
	public String addTask(@ToolParam(description = "what needs to be done") String title,
			@ToolParam(description = "due date, if any: yyyy-MM-dd, or a relative day like tomorrow or next friday", required = false) String due) {
		// small models often pass 'next friday' as is: resolve it here instead of trusting the prompt
		LocalDate resolved = ClockTools.parse(due, LocalDate.now(this.zone));
		if (resolved != null) {
			due = resolved.toString();
		}
		this.jdbc.sql("INSERT INTO tasks(title, due) VALUES (?, ?)").params(title, due).update();
		return "Task added: " + title + (due == null || due.isBlank() ? "" : " (due " + due + ")");
	}

	@Tool(description = "List the open tasks, with their ids")
	public String listTasks() {
		List<String> tasks = this.jdbc
			.sql("SELECT '#' || id || ' ' || title || COALESCE(' (due ' || due || ')', '') FROM tasks WHERE done = 0 ORDER BY COALESCE(due, '9999'), id")
			.query(String.class)
			.list();
		return tasks.isEmpty() ? "No open tasks." : String.join("\n", tasks);
	}

	@Tool(description = "Mark a task as done, by its id")
	public String completeTask(@ToolParam(description = "the task id, as shown by listTasks") int id) {
		int updated = this.jdbc.sql("UPDATE tasks SET done = 1 WHERE id = ?").param(id).update();
		return updated == 0 ? "There is no task #" + id + "." : "Task #" + id + " done.";
	}

}
