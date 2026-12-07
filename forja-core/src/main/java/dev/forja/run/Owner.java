package dev.forja.run;

import org.springframework.ai.agent.AttributeKey;
import org.springframework.ai.agent.ExecutionContext;

/**
 * Which agent a context belongs to. Interceptors of an outer agent also wrap the calls of
 * its subagents, so each Forja interceptor only acts on the calls of its own agent.
 */
public final class Owner {

	public static final AttributeKey<String> KEY = AttributeKey.of("forja.owner", String.class);

	private Owner() {
	}

	public static boolean is(ExecutionContext context, String agent) {
		return agent.equals(context.getAttribute(KEY));
	}

}
