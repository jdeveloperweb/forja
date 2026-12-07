package dev.forja.reliability;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.model.ModelCallInterceptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import dev.forja.run.Owner;
import dev.forja.run.RepairEvent;
import dev.forja.run.RunState;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fixes small open-weight models need most, applied to each model response before the
 * agent loop acts on it:
 * <ol>
 * <li>a tool call written as text in the answer becomes a real tool call,</li>
 * <li>a misspelled tool name is matched to the closest real one,</li>
 * <li>broken JSON arguments are repaired,</li>
 * <li>a tool that does not exist is reported back to the model, which tries again,</li>
 * <li>past the step budget, the model is asked to answer with what it has.</li>
 * </ol>
 * Every fix is published as a {@link RepairEvent}.
 */
public class ToolCallRepair implements ModelCallInterceptor {

	private static final Pattern TAGGED = Pattern.compile("<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", Pattern.DOTALL);

	private static final Pattern FENCED = Pattern.compile("```(?:json)?\\s*(\\{.*?\\})\\s*```", Pattern.DOTALL);

	private static final Pattern NAMED = Pattern.compile("\\{\\s*\"(?:name|function)\"");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final int RETRIES = 2;

	private final RunState state;

	public ToolCallRepair(RunState state) {
		this.state = state;
	}

	@Override
	public ChatResponse aroundModelCall(Joinpoint joinpoint, Prompt prompt, ExecutionContext context) {
		if (!Owner.is(context, this.state.spec().name())) {
			return joinpoint.proceed(prompt, context);
		}
		int step = this.state.modelCalls().incrementAndGet();
		boolean overBudget = step > this.state.spec().options().maxSteps();
		Prompt current = overBudget ? withNote(prompt,
				"You have used all your steps. Do not call any tool. Answer the user now with what you already know.")
				: prompt;
		if (overBudget) {
			publish(context, "step-budget", "Step " + step + " is over the budget of "
					+ this.state.spec().options().maxSteps() + ": asked the model to answer now");
		}
		for (int attempt = 0;; attempt++) {
			ChatResponse response = joinpoint.proceed(current, context);
			if (response == null || response.getResult() == null) {
				return response;
			}
			AssistantMessage message = response.getResult().getOutput();
			List<ToolCall> calls = new ArrayList<>(message.getToolCalls());
			String text = message.getText();

			if (calls.isEmpty() && !overBudget) {
				ToolCall fromText = toolCallInText(text);
				if (fromText != null) {
					publish(context, "text-tool-call", "The model wrote the call to " + fromText.name()
							+ " as text: turned it into a real tool call");
					calls.add(fromText);
					text = "";
				}
			}
			if (calls.isEmpty()) {
				return response;
			}
			if (overBudget) {
				publish(context, "step-budget", "Dropped " + calls.size() + " tool call(s) past the step budget");
				return replace(response, message, text == null || text.isBlank()
						? "I could not finish this within my step budget." : text, List.of());
			}

			List<ToolCall> repaired = new ArrayList<>();
			List<String> unknown = new ArrayList<>();
			for (ToolCall call : calls) {
				String name = resolveName(call.name());
				if (name == null) {
					unknown.add(call.name());
					continue;
				}
				if (!name.equals(call.name())) {
					publish(context, "tool-name", "'" + call.name() + "' does not exist: used '" + name + "'");
				}
				String args = repairArguments(call.arguments());
				if (!args.equals(call.arguments() == null ? "" : call.arguments())) {
					publish(context, "arguments", "Repaired the arguments of " + name + ": " + args);
				}
				repaired.add(new ToolCall(call.id() == null || call.id().isBlank() ? UUID.randomUUID().toString()
						: call.id(), "function", name, args));
			}
			if (unknown.isEmpty()) {
				return repaired.equals(message.getToolCalls()) && text == message.getText() ? response
						: replace(response, message, text, repaired);
			}
			if (attempt < RETRIES) {
				publish(context, "unknown-tool", "The model called " + unknown
						+ ", which do not exist: told it the real tools and asked again");
				current = withNote(prompt, "The tool(s) " + unknown + " do not exist. The only tools you can call are: "
						+ String.join(", ", this.state.toolNames()) + ". Call one of them, or answer directly.");
				continue;
			}
			publish(context, "unknown-tool", "Gave up on " + unknown + " after " + RETRIES + " retries");
			return replace(response, message, text, repaired);
		}
	}

	/** Exact name, then case and separator insensitive, then the closest by edit distance. */
	String resolveName(String name) {
		if (name == null) {
			return null;
		}
		if (this.state.toolNames().contains(name)) {
			return name;
		}
		String wanted = normalize(name);
		String best = null;
		int bestDistance = Integer.MAX_VALUE;
		for (String candidate : this.state.toolNames()) {
			String c = normalize(candidate);
			if (c.equals(wanted) || wanted.endsWith(c) || c.endsWith(wanted)) {
				return candidate;
			}
			int d = distance(c, wanted);
			if (d < bestDistance) {
				bestDistance = d;
				best = candidate;
			}
		}
		return bestDistance <= Math.max(2, wanted.length() / 4) ? best : null;
	}

	private ToolCall toolCallInText(String text) {
		if (text == null || !text.contains("{")) {
			return null;
		}
		List<String> candidates = new ArrayList<>();
		for (Pattern p : List.of(TAGGED, FENCED)) {
			Matcher m = p.matcher(text);
			while (m.find()) {
				candidates.add(m.group(1));
			}
		}
		String trimmed = text.strip();
		if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
			candidates.add(trimmed);
		}
		// small models also break the tags ("brtc {...}</tool_call>"): take any balanced object
		// that names a tool, wherever it sits in the text
		Matcher named = NAMED.matcher(text);
		while (named.find()) {
			String object = balanced(text, named.start());
			if (object != null) {
				candidates.add(object);
			}
		}
		for (String candidate : candidates) {
			try {
				JsonNode node = JSON.readTree(repairArguments(candidate));
				String name = node.path("name").asString(node.path("function").path("name").asString(""));
				JsonNode args = node.has("arguments") ? node.get("arguments")
						: node.has("parameters") ? node.get("parameters") : node.path("function").path("arguments");
				String resolved = resolveName(name);
				if (resolved != null) {
					String argText = args.isString() ? args.asString() : args.isMissingNode() ? "{}" : args.toString();
					return new ToolCall(UUID.randomUUID().toString(), "function", resolved, argText);
				}
			}
			catch (RuntimeException ex) {
				// not a tool call
			}
		}
		return null;
	}

	/** The JSON object that starts at {@code start}, braces balanced outside strings; null if it never closes. */
	static String balanced(String text, int start) {
		int depth = 0;
		boolean inString = false;
		for (int i = start; i < text.length(); i++) {
			char c = text.charAt(i);
			if (inString) {
				if (c == '\\') {
					i++;
				}
				else if (c == '"') {
					inString = false;
				}
			}
			else if (c == '"') {
				inString = true;
			}
			else if (c == '{') {
				depth++;
			}
			else if (c == '}' && --depth == 0) {
				return text.substring(start, i + 1);
			}
		}
		return null;
	}

	/** Makes the arguments valid JSON object text, or {@code {}} when nothing can be saved. */
	static String repairArguments(String args) {
		if (args == null || args.isBlank()) {
			return "{}";
		}
		if (isObject(args)) {
			return args;
		}
		String fixed = args.strip();
		Matcher fenced = FENCED.matcher(fixed);
		if (fenced.find()) {
			fixed = fenced.group(1);
		}
		int start = fixed.indexOf('{');
		int end = fixed.lastIndexOf('}');
		if (start >= 0 && end > start) {
			fixed = fixed.substring(start, end + 1);
		}
		else if (start >= 0) {
			fixed = fixed.substring(start) + "}";
		}
		fixed = fixed.replaceAll(",\\s*([}\\]])", "$1");
		if (!isObject(fixed) && fixed.contains("'")) {
			fixed = fixed.replace('\'', '"');
		}
		if (!isObject(fixed)) {
			fixed = fixed.replaceAll("([{,]\\s*)([A-Za-z_][A-Za-z0-9_]*)\\s*:", "$1\"$2\":");
		}
		return isObject(fixed) ? fixed : "{}";
	}

	private static boolean isObject(String text) {
		try {
			return JSON.readTree(text).isObject();
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

	private static Prompt withNote(Prompt prompt, String note) {
		List<Message> messages = new ArrayList<>(prompt.getInstructions());
		messages.add(new UserMessage("[note from the system] " + note));
		return new Prompt(messages, prompt.getOptions());
	}

	private static ChatResponse replace(ChatResponse response, AssistantMessage message, String text,
			List<ToolCall> calls) {
		AssistantMessage fixed = AssistantMessage.builder()
			.content(text == null ? "" : text)
			.properties(message.getMetadata() == null ? Map.of() : message.getMetadata())
			.toolCalls(calls)
			.build();
		return ChatResponse.builder()
			.from(response)
			.generations(List.of(new Generation(fixed, response.getResult().getMetadata())))
			.build();
	}

	private void publish(ExecutionContext context, String kind, String detail) {
		context.getPipeline().publish(new RepairEvent(context.getPath(), kind, detail));
	}

	private static String normalize(String name) {
		return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	private static int distance(String a, String b) {
		int[] prev = new int[b.length() + 1];
		int[] cur = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++) {
			prev[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			cur[0] = i;
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
			}
			int[] t = prev;
			prev = cur;
			cur = t;
		}
		return prev[b.length()];
	}

}
