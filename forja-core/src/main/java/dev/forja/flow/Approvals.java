package dev.forja.flow;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The human step of a flow: the run waits, on its own virtual thread, until someone
 * answers from the Studio (or Telegram).
 */
public class Approvals {

	private final Map<String, CompletableFuture<Answer>> waiting = new ConcurrentHashMap<>();

	public String open() {
		String id = UUID.randomUUID().toString();
		this.waiting.put(id, new CompletableFuture<>());
		return id;
	}

	public Answer await(String id, Duration timeout) {
		try {
			return this.waiting.get(id).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (Exception ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			return new Answer(false, "No answer in time");
		}
		finally {
			this.waiting.remove(id);
		}
	}

	public boolean answer(String id, boolean approved, String comment) {
		CompletableFuture<Answer> future = this.waiting.get(id);
		return future != null && future.complete(new Answer(approved, comment == null ? "" : comment));
	}

	public record Answer(boolean approved, String comment) {
	}

}
