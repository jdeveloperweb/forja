package dev.forja.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.model.ModelCallInterceptor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * A replay's model calls see the rebuilt conversation: it goes right after the instructions,
 * in place of the user message the run starts with. Tool results in it are the recorded ones,
 * so nothing runs again; only what the model does next is new.
 */
public class ReplayHistory implements ModelCallInterceptor {

	private final String agent;

	private final List<Message> history;

	private final String input;

	public ReplayHistory(String agent, List<Message> history, String input) {
		this.agent = agent;
		this.history = List.copyOf(history);
		this.input = input;
	}

	@Override
	public ChatResponse aroundModelCall(Joinpoint joinpoint, Prompt prompt, ExecutionContext context) {
		if (!Owner.is(context, this.agent)) {
			return joinpoint.proceed(prompt, context);
		}
		return joinpoint.proceed(rewrite(prompt, this.history, this.input), context);
	}

	/**
	 * Instructions first, then the history, then what the run added after its first message
	 * (the model's new calls, their results, a note asking it to try again). The first message,
	 * when it is the replay's input, is already the history's own.
	 */
	static Prompt rewrite(Prompt prompt, List<Message> history, String input) {
		List<Message> messages = prompt.getInstructions();
		List<Message> out = new ArrayList<>();
		int i = 0;
		while (i < messages.size() && messages.get(i) instanceof SystemMessage) {
			out.add(messages.get(i++));
		}
		out.addAll(history);
		boolean dropped = false;
		for (; i < messages.size(); i++) {
			Message m = messages.get(i);
			if (!dropped && m instanceof UserMessage u && Objects.equals(u.getText(), input)) {
				dropped = true;
				continue;
			}
			out.add(m);
		}
		return new Prompt(out, prompt.getOptions());
	}

}
