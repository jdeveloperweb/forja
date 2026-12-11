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

	private final Map<String, String> labels = new ConcurrentHashMap<>();

	public String open() {
		String id = UUID.randomUUID().toString();
		this.waiting.put(id, new CompletableFuture<>());
		return id;
	}

	/** Opens a wait and remembers what it is about (the step), for whoever answers it. */
	public String open(String label) {
		String id = open();
		this.labels.put(id, label == null ? "" : label);
		return id;
	}

	/** What a wait still open is about; empty when it was opened without a label or is gone. */
	public String label(String id) {
		return this.labels.getOrDefault(id, "");
	}

	public Answer await(String id, Duration timeout) {
		try {
			return this.waiting.get(id).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (Exception ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			return new Answer(false, "No answer in time", "", System.currentTimeMillis());
		}
		finally {
			this.waiting.remove(id);
			this.labels.remove(id);
		}
	}

	public boolean answer(String id, boolean approved, String comment) {
		return answer(id, approved, comment, "");
	}

	/** @param by who answered (a user name), shown in the run's trace */
	public boolean answer(String id, boolean approved, String comment, String by) {
		CompletableFuture<Answer> future = this.waiting.get(id);
		return future != null && future.complete(new Answer(approved, comment == null ? "" : comment,
				by == null ? "" : by, System.currentTimeMillis()));
	}

	/** @param by who answered; empty when unknown. @param at when, in epoch millis */
	public record Answer(boolean approved, String comment, String by, long at) {
	}

}
