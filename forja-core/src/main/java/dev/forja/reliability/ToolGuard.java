package dev.forja.reliability;

import java.util.Map;

import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.tools.ToolCallInterceptor;
import org.springframework.ai.tool.ToolCallback;

import dev.forja.run.ConfirmationEvent;
import dev.forja.run.Owner;
import dev.forja.run.RepairEvent;
import dev.forja.run.RunState;

/**
 * Wraps each tool call: stops loops of identical calls, and holds the tools marked
 * {@code confirm} until a human approves them.
 */
public class ToolGuard implements ToolCallInterceptor {

	private static final int MAX_IDENTICAL_CALLS = 2;

	private final RunState state;

	private final Confirmations confirmations;

	private final Map<String, ToolCallback> callbacks;

	public ToolGuard(RunState state, Confirmations confirmations, Map<String, ToolCallback> callbacks) {
		this.state = state;
		this.confirmations = confirmations;
		this.callbacks = callbacks;
	}

	@Override
	public String aroundToolCall(Joinpoint joinpoint, String name, String arguments, ExecutionContext context) {
		if (!Owner.is(context, this.state.spec().name())) {
			return joinpoint.proceed(name, arguments, context);
		}
		String key = name + " " + (arguments == null ? "" : arguments.replaceAll("\\s+", ""));
		int count = this.state.callCounts().merge(key, 1, Integer::sum);
		if (count > MAX_IDENTICAL_CALLS) {
			context.getPipeline().publish(new RepairEvent(context.getPath(), "loop",
					name + " was called " + count + " times with the same arguments: told the model to stop"));
			return "You already called " + name + " with these exact arguments and got the result above. "
					+ "Do not call it again. Answer the user with what you have.";
		}
		if (this.state.spec().needsConfirmation(name)) {
			Confirmations.Pending pending = this.confirmations.request(this.state.spec().name(),
					this.state.sessionId(), name, arguments, this.callbacks.get(name));
			context.getPipeline().publish(new ConfirmationEvent(context.getPath(), pending.id(), name, arguments));
			return "NOT EXECUTED YET: this action needs the user's approval. Tell the user, in one short sentence, "
					+ "exactly what you are about to do, and that it will happen once they approve it.";
		}
		return joinpoint.proceed(name, arguments, context);
	}

}
