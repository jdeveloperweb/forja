package dev.forja.spec;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Everything that defines an agent. This is what the Studio's workbench edits and what
 * lives in {@code agents/<name>.yaml}.
 *
 * <pre>
 * name: assistant
 * models:
 *   chat: qwen2.5:7b
 * instructions: You are a personal assistant. Be brief.
 * tools: [clock, notes]
 * </pre>
 *
 * Only {@code name} and {@code models.chat} are required: every other block is optional
 * and plugs into the agent when present. {@code team} lists other agents this one can
 * delegate to: each of them becomes a tool, named after the agent.
 *
 * <p>{@code language} is the language the agent answers in: {@code auto} (the default)
 * mirrors whatever language the user writes in; a tag such as {@code pt-BR} or {@code en}
 * pins it, whatever language the instructions are written in.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record AgentSpec(String name, String description, Models models, String instructions, String language,
		List<String> tools,
		List<String> confirm, Memory memory, List<McpServer> mcp, List<String> knowledge, List<String> team,
		Options options) {

	public AgentSpec {
		tools = tools == null ? List.of() : List.copyOf(tools);
		confirm = confirm == null ? List.of() : List.copyOf(confirm);
		mcp = mcp == null ? List.of() : List.copyOf(mcp);
		knowledge = knowledge == null ? List.of() : List.copyOf(knowledge);
		team = team == null ? List.of() : List.copyOf(team);
		memory = memory == null ? Memory.DEFAULT : memory;
		options = options == null ? Options.DEFAULT : options;
	}

	/**
	 * One open-weight model per role, so each job goes to the smallest model that can do it.
	 *
	 * @param chat the model driving the agent loop and calling tools (required)
	 * @param router a small model that sends hard requests to {@code reasoning}
	 * @param reasoning a bigger model, used only when the router asks for it
	 * @param vision a multimodal model, exposed to the agent as the {@code look_at_image} tool
	 * @param embedding the embedding model behind long-term memory and knowledge search
	 * @param fallback the model ladder: when a run on {@code chat} fails (an error, the required
	 * tool never passed, the answer never matched its schema), it runs again on the next model
	 * here, in order, e.g. a 3b, then a 7b, then a paid one
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Models(String chat, String router, String reasoning, String vision, String embedding,
			List<String> fallback) {

		public Models {
			fallback = fallback == null ? List.of() : List.copyOf(fallback);
		}

		public Models(String chat, String router, String reasoning, String vision, String embedding) {
			this(chat, router, reasoning, vision, embedding, List.of());
		}

	}

	/**
	 * @param turns how many recent turns of the conversation the agent keeps (short-term)
	 * @param longTerm whether the agent can remember facts across conversations
	 * @param recall how many remembered facts are recalled before each answer
	 */
	public record Memory(Integer turns, Boolean longTerm, Integer recall) {

		public static final Memory DEFAULT = new Memory(8, true, 3);

		public Memory {
			turns = turns == null || turns < 1 ? 8 : turns;
			longTerm = longTerm == null || longTerm;
			recall = recall == null || recall < 0 ? 3 : recall;
		}

	}

	/**
	 * An MCP server whose tools the agent can call: {@code stdio} runs a command,
	 * {@code http} connects to a Streamable HTTP endpoint.
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record McpServer(String name, String transport, String command, List<String> args,
			Map<String, String> env, String url, List<String> tools) {
	}

	/**
	 * Generation settings, tuned by default for a CPU-only box.
	 *
	 * @param temperature low by default: tool calling needs precision, not creativity
	 * @param contextWindow tokens of context given to the model. Keep it the same for every
	 * agent sharing a model: Ollama reloads the whole model when it changes
	 * @param maxSteps upper bound on model calls in a single run
	 * @param mustUse tools the agent has to call before it answers (one of them is enough).
	 * Small models sometimes answer as if they had used a tool; when the answer comes without
	 * one, Forja asks once more, saying which tool to use
	 * @param answer what the answer may hold: {@code text} (the default) or {@code code}, for
	 * agents whose answer is only code: the words around the code blocks are dropped, and so is
	 * the {@code return [{ case, got, expected }]} used to prove it
	 * @param timeoutSeconds the longest a run may take before it is stopped (null: no limit)
	 * @param monthlyBudgetUsd the most its paid models may cost in a calendar month; once spent,
	 * runs on paid models are refused (null: no limit)
	 * @param output a JSON Schema the answer must match: the answer is then only that JSON,
	 * checked, and the agent is asked again when it does not match
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Options(Double temperature, Integer contextWindow, Integer maxSteps, List<String> mustUse,
			String answer, Integer timeoutSeconds, Double monthlyBudgetUsd, Map<String, Object> output) {

		public static final Options DEFAULT = new Options(0.2, 4096, 8, List.of(), "text");

		public Options {
			temperature = temperature == null ? 0.2 : temperature;
			contextWindow = contextWindow == null || contextWindow < 1024 ? 4096 : contextWindow;
			maxSteps = maxSteps == null || maxSteps < 1 ? 8 : maxSteps;
			mustUse = mustUse == null ? List.of() : List.copyOf(mustUse);
			answer = "code".equalsIgnoreCase(answer == null ? "" : answer.strip()) ? "code" : "text";
			timeoutSeconds = timeoutSeconds == null || timeoutSeconds < 1 ? null : timeoutSeconds;
			monthlyBudgetUsd = monthlyBudgetUsd == null || monthlyBudgetUsd < 0 ? null : monthlyBudgetUsd;
			output = output == null || output.isEmpty() ? null : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(output));
		}

		public Options(Double temperature, Integer contextWindow, Integer maxSteps, List<String> mustUse) {
			this(temperature, contextWindow, maxSteps, mustUse, "text");
		}

		public Options(Double temperature, Integer contextWindow, Integer maxSteps, List<String> mustUse,
				String answer) {
			this(temperature, contextWindow, maxSteps, mustUse, answer, null, null, null);
		}

		/** Whether the answer is code alone. */
		public boolean codeOnly() {
			return "code".equals(this.answer);
		}

	}

	/** Language tags the Studio offers, with the name a model understands best. */
	public static final Map<String, String> LANGUAGES = Map.of("pt-BR", "Brazilian Portuguese", "pt-PT",
			"European Portuguese", "en", "English", "es", "Spanish", "fr", "French", "de", "German", "it", "Italian");

	/** The rule appended to the system prompt so the model answers in the right language. */
	public String languageRule() {
		return languageRule(null);
	}

	/**
	 * The language rule for one message. With {@code auto}, the language is read from what the
	 * user wrote and named outright: a small model follows "answer in Portuguese" far better than
	 * "answer in the user's language".
	 */
	public String languageRule(String userText) {
		String name = answerLanguage(userText);
		if (name == null) {
			return "Always answer in the same language as the user's last message, even when these instructions or tool results are in another language.";
		}
		return "The user writes in " + name + ". Always answer in " + name
				+ ", even when these instructions, the code or tool results are in another language.";
	}

	/** The language the answer must be in, by name; null when auto and the message does not tell. */
	public String answerLanguage(String userText) {
		if (this.language == null || this.language.isBlank() || this.language.equalsIgnoreCase("auto")) {
			return Languages.detect(userText);
		}
		return LANGUAGES.getOrDefault(this.language, this.language);
	}

	/** The tools that need a human "yes" before they run. */
	public boolean needsConfirmation(String toolName) {
		return this.confirm.contains(toolName);
	}

}
