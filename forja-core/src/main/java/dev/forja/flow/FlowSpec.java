package dev.forja.flow;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A pipeline of agents, as drawn on the canvas, in {@code flows/<name>.yaml}.
 *
 * <pre>
 * name: write-a-post
 * steps:
 *   - id: research
 *     agent: researcher
 *   - id: write
 *     agent: writer
 *     input: "Write a short post from these notes:\n{{research}}"
 *   - id: check
 *     type: approve
 *     question: "Publish this post?"
 * </pre>
 *
 * Steps run in order. In an {@code input} template, {@code {{input}}} is what the flow was
 * given, {@code {{previous}}} the output of the step before, and {@code {{<id>}}} the
 * output of any earlier step.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record FlowSpec(String name, String description, List<Step> steps) {

	public FlowSpec {
		steps = steps == null ? List.of() : List.copyOf(steps);
	}

	/**
	 * @param type {@code agent} (default), {@code parallel} (runs {@code agents} at once and
	 * joins their answers) or {@code approve} (waits for a human)
	 * @param x where the step sits on the canvas
	 * @param y where the step sits on the canvas
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Step(String id, String type, String agent, List<String> agents, String input, String question,
			Integer x, Integer y) {

		public String kind() {
			return this.type == null || this.type.isBlank() ? "agent" : this.type;
		}

	}

}
