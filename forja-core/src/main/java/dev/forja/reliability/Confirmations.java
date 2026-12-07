package dev.forja.reliability;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.ai.tool.ToolCallback;

/**
 * Actions waiting for a human "yes". The model proposes, the human decides, and the code
 * executes: the model never runs a confirmed tool by itself.
 */
public class Confirmations {

	private final Map<String, Pending> pending = new ConcurrentHashMap<>();

	public Pending request(String agent, String session, String tool, String arguments, ToolCallback callback) {
		Pending p = new Pending(UUID.randomUUID().toString(), agent, session, tool, arguments, callback,
				System.currentTimeMillis());
		this.pending.put(p.id(), p);
		return p;
	}

	public Pending take(String id) {
		Pending p = this.pending.remove(id);
		if (p == null) {
			throw new IllegalArgumentException("No pending action " + id + ": it was already answered or expired");
		}
		return p;
	}

	public List<Pending> list() {
		return List.copyOf(this.pending.values());
	}

	public record Pending(String id, String agent, String session, String tool, String arguments,
			ToolCallback callback, long createdAt) {
	}

}
