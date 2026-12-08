package dev.forja.crivo;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The evals of an agent, in {@code crivo/<agent>.yaml}:
 *
 * <pre>
 * judgeModel: qwen2.5:7b      # optional: the model that grades "judge" (default: the model under test)
 * minScore: 80                # optional: the score a model needs to pass (default 80)
 * cases:
 *   - id: reminder
 *     input: Remind me to pay the power bill tomorrow at 9am
 *     expect:
 *       tools: [createReminder]
 *       args:
 *         createReminder: { text: "(?i)power" }
 *       answer: ["(?i)remind"]
 *   - id: cpf
 *     input: faz uma função que valida CPF
 *     expect:
 *       tools: [runCode]
 *       toolsPass: true          # the last call of each tool above worked (checks right, no error)
 *       language: pt-BR          # the answer is in this language
 *       maxSeconds: 120          # and came in time
 *       judge: The answer has TypeScript code and says which checks passed.
 * </pre>
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record CrivoSpec(String judgeModel, Integer minScore, List<Case> cases) {

	public CrivoSpec {
		cases = cases == null ? List.of() : List.copyOf(cases);
		minScore = minScore == null ? 80 : minScore;
	}

	public CrivoSpec(List<Case> cases) {
		this(null, null, cases);
	}

	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Case(String id, String input, Expect expect) {

		public Case {
			expect = expect == null ? new Expect(null, null, null, null) : expect;
		}

	}

	/**
	 * @param tools tools that must be called
	 * @param notTools tools that must not be called (use {@code ["*"]} for "no tool at all")
	 * @param args for a tool, a regex each argument must match
	 * @param answer regexes the final answer must match
	 * @param toolsPass the last call of each tool in {@code tools} (of every tool called, when
	 * {@code tools} is empty) must have worked: no error, its checks right
	 * @param language the language the answer must be in: pt-BR, en, es…
	 * @param maxSeconds the longest the run may take
	 * @param judge what a good answer does, in plain words: a model reads the answer and says
	 * whether it does
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Expect(List<String> tools, List<String> notTools, Map<String, Map<String, String>> args,
			List<String> answer, Boolean toolsPass, String language, Integer maxSeconds, String judge) {

		public Expect {
			tools = tools == null ? List.of() : tools;
			notTools = notTools == null ? List.of() : notTools;
			args = args == null ? Map.of() : args;
			answer = answer == null ? List.of() : answer;
		}

		public Expect(List<String> tools, List<String> notTools, Map<String, Map<String, String>> args,
				List<String> answer) {
			this(tools, notTools, args, answer, null, null, null, null);
		}

	}

}
