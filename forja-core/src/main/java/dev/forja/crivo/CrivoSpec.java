package dev.forja.crivo;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The test cases of an agent, in {@code crivo/<agent>.yaml}:
 *
 * <pre>
 * cases:
 *   - id: reminder
 *     input: Remind me to pay the power bill tomorrow at 9am
 *     expect:
 *       tools: [createReminder]
 *       args:
 *         createReminder: { text: "(?i)power" }
 *       answer: ["(?i)remind"]
 * </pre>
 */
public record CrivoSpec(List<Case> cases) {

	public CrivoSpec {
		cases = cases == null ? List.of() : List.copyOf(cases);
	}

	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Case(String id, String input, Expect expect) {
	}

	/**
	 * @param tools tools that must be called
	 * @param notTools tools that must not be called (use {@code ["*"]} for "no tool at all")
	 * @param args for a tool, a regex each argument must match
	 * @param answer regexes the final answer must match
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Expect(List<String> tools, List<String> notTools, Map<String, Map<String, String>> args,
			List<String> answer) {

		public Expect {
			tools = tools == null ? List.of() : tools;
			notTools = notTools == null ? List.of() : notTools;
			args = args == null ? Map.of() : args;
			answer = answer == null ? List.of() : answer;
		}

	}

}
