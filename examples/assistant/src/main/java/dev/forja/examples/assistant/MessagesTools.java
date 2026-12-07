package dev.forja.examples.assistant;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.tool.Toolset;

/**
 * Sending a message acts on other people, so the agents list it under {@code confirm}:
 * the agent proposes it, a human approves it, and only then it runs. This example keeps
 * an outbox; plug WhatsApp or e-mail in here.
 */
@Toolset(name = "messages", description = "Send messages (needs your approval)")
public class MessagesTools {

	private final JdbcClient jdbc;

	MessagesTools(JdbcClient jdbc) {
		this.jdbc = jdbc;
		jdbc.sql("CREATE TABLE IF NOT EXISTS outbox (id INTEGER PRIMARY KEY AUTOINCREMENT, recipient TEXT, text TEXT, sent_at TEXT DEFAULT CURRENT_TIMESTAMP)")
			.update();
	}

	@Tool(description = "Send a message to a person")
	public String sendMessage(@ToolParam(description = "who receives it") String to,
			@ToolParam(description = "the message") String text) {
		this.jdbc.sql("INSERT INTO outbox(recipient, text) VALUES (?, ?)").params(to, text).update();
		return "Message sent to " + to + ".";
	}

}
