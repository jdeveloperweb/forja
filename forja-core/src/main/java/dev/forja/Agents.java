package dev.forja;

import java.time.Duration;
import java.util.List;

import dev.forja.run.AgentRunner;

/**
 * The plain way to call an agent from Java: inject it and ask.
 *
 * <pre>
 * &#64;RestController
 * class HelpController {
 *     private final Agents agents;
 *     HelpController(Agents agents) { this.agents = agents; }
 *
 *     &#64;PostMapping("/help")
 *     String help(&#64;RequestBody String question) {
 *         return agents.ask("helper", question);
 *     }
 * }
 * </pre>
 *
 * Calls made here count as source {@code app} and use the published version of the agent, when
 * there is one (like the HTTP API and the triggers).
 */
public class Agents {

	/** How long {@link #ask} waits for an answer by default. */
	public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);

	private final AgentRunner runner;

	public Agents(AgentRunner runner) {
		this.runner = runner;
	}

	/** Asks an agent once, without a conversation, and returns its answer. */
	public String ask(String agent, String text) {
		return ask(agent, null, text);
	}

	/**
	 * Asks an agent inside a conversation: the same {@code session} (your user's id, a ticket
	 * number...) keeps what was said before.
	 *
	 * @throws AgentFailedException when the run did not complete
	 */
	public String ask(String agent, String session, String text) {
		AgentRunner.Result result = run(agent, session, text, DEFAULT_TIMEOUT);
		if (!result.completed()) {
			throw new AgentFailedException(agent, result);
		}
		return result.output() == null ? "" : result.output();
	}

	/** Runs an agent and returns everything: status, output, tokens, the trace. */
	public AgentRunner.Result run(String agent, String session, String text, Duration timeout) {
		return this.runner.run(AgentRunner.Request.agent(agent, session == null || session.isBlank() ? null : session,
				text, List.of(), "app"), e -> {
				}, timeout);
	}

	/** Runs a flow and returns its last step's output. */
	public String runFlow(String flow, String text) {
		AgentRunner.Result result = this.runner.run(AgentRunner.Request.flow(flow, text, "app"), e -> {
		}, null);
		if (!result.completed()) {
			throw new AgentFailedException(flow, result);
		}
		return result.output() == null ? "" : result.output();
	}

	/** Forgets a conversation. */
	public void forget(String agent, String session) {
		this.runner.forget(agent, session);
	}

	/** A run that failed, was cancelled or timed out; {@link #result()} has the details. */
	public static class AgentFailedException extends RuntimeException {

		private final transient AgentRunner.Result result;

		public AgentFailedException(String target, AgentRunner.Result result) {
			super("'" + target + "' did not answer (" + result.record().status() + ")"
					+ (result.record().error() == null ? "" : ": " + result.record().error()));
			this.result = result;
		}

		public AgentRunner.Result result() {
			return this.result;
		}

	}

}
