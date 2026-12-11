package dev.forja.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;

import dev.forja.spec.AgentSpec;

/**
 * Doing a run again from one of its steps: the conversation up to that step is rebuilt from
 * the recorded trace (the user's message, the model's tool calls and the tools' results,
 * reused as they were: no tool runs again), and the model takes it from there, maybe with
 * another model, other instructions, or a tool result edited by hand.
 * <p>
 * A step is the index of a top-level {@code model.started} or {@code tool.started} event in
 * the run's trace. From a model call, that call is made again. From a tool call, its result
 * (the recorded one, or the edited one) is handed to the model, which goes on from there.
 */
public final class Replay {

	/** What {@code run.started} carries when the trace holds all a replay needs. */
	public static final String FULL = "full";

	private Replay() {
	}

	/**
	 * One message of the rebuilt conversation. {@code user}: the text. {@code assistant}: what
	 * the model wrote and the tools it called, each call with the result it got back.
	 */
	public record Turn(String role, String text, List<Call> calls) {

		public Turn {
			calls = calls == null ? List.of() : List.copyOf(calls);
			text = text == null ? "" : text;
		}

		static Turn user(String text) {
			return new Turn("user", text, List.of());
		}

	}

	/** A tool call and its result, as the model saw it. */
	public record Call(String id, String name, String arguments, String result) {
	}

	/** A step that can be done again, as the Studio lists it. */
	public record Step(int step, String kind, int call, String name, String arguments, String result, Boolean ok) {
	}

	/**
	 * What the replay starts from.
	 *
	 * @param input the user message of the attempt the step belongs to
	 * @param history the conversation before the model takes over, ending with that input and
	 * the reused exchanges
	 * @param modelCalls model calls already made in that attempt (they count against maxSteps)
	 * @param tool the tool step chosen, or null when the step is a model call
	 * @param editedResult the result typed by hand for that tool, or null
	 */
	public record Plan(String of, int step, String input, List<Turn> history, int modelCalls, String tool,
			String editedResult) {

		/** The reused tool calls, in order: their results count for mustUse. */
		public List<Call> reused() {
			List<Call> out = new ArrayList<>();
			int start = startOfAttempt();
			for (int i = start; i < this.history.size(); i++) {
				out.addAll(this.history.get(i).calls());
			}
			return out;
		}

		private int startOfAttempt() {
			for (int i = this.history.size() - 1; i >= 0; i--) {
				if (this.history.get(i).role().equals("user") && this.history.get(i).text().equals(this.input)) {
					return i;
				}
			}
			return 0;
		}

	}

	/** Why a run cannot be done again from a step, or null when it can. */
	public static String unavailable(RunStore.RunWithTrace run) {
		if (run.trace().isEmpty()) {
			return "This run has no recorded steps.";
		}
		Map<String, Object> started = run.trace().get(0).data();
		if (started.containsKey("flow") || run.trace().stream().anyMatch(e -> e.type().equals("step.started"))) {
			return "Only agent runs can be done again from a step, not flows.";
		}
		if (!FULL.equals(started.get("history"))) {
			return "This run was recorded before Forja kept what each step said and got back: run it again to be able to replay it.";
		}
		if (number(started.get("images")) > 0) {
			return "This run had images attached, and images are not kept with the run.";
		}
		return null;
	}

	/** The top-level model and tool calls of a run, in order. */
	public static List<Step> steps(List<ForjaEvent> trace) {
		List<Step> steps = new ArrayList<>();
		int call = 0;
		Map<Integer, Integer> open = new LinkedHashMap<>();
		boolean auto = false;
		for (int i = 0; i < trace.size(); i++) {
			ForjaEvent e = trace.get(i);
			if (!top(e)) {
				continue;
			}
			Map<String, Object> d = e.data();
			switch (e.type()) {
				case "model.started" -> {
					call++;
					steps.add(new Step(i, "model", call, string(d.get("model")), null, null, null));
				}
				case "tool.started" -> {
					auto = Boolean.TRUE.equals(d.get("auto"));
					if (!auto) {
						open.put(steps.size(), i);
						steps.add(new Step(i, "tool", call, string(d.get("name")), string(d.get("arguments")), null, null));
					}
				}
				case "tool.completed", "tool.failed" -> {
					if (Boolean.TRUE.equals(d.get("auto")) || auto) {
						auto = false;
						continue;
					}
					String name = string(d.get("name"));
					for (Map.Entry<Integer, Integer> o : open.entrySet()) {
						Step s = steps.get(o.getKey());
						if (s.name().equals(name)) {
							boolean failed = e.type().equals("tool.failed");
							steps.set(o.getKey(), new Step(s.step(), s.kind(), s.call(), s.name(), s.arguments(),
									failed ? "Error: " + string(d.get("error")) : resultOf(d), failed ? false
											: d.get("ok") instanceof Boolean b ? b : null));
							open.remove(o.getKey());
							break;
						}
					}
				}
				default -> {
				}
			}
		}
		return steps;
	}

	/**
	 * Rebuilds the conversation up to {@code step}.
	 *
	 * @param earlier the turns before this run in its conversation (user and assistant text),
	 * oldest first
	 * @param toolResult for a tool step, the result to hand to the model instead of the
	 * recorded one; null keeps the recorded one
	 * @throws IllegalArgumentException when the step is not a top-level model or tool call
	 */
	public static Plan plan(String runId, List<ForjaEvent> trace, int step, List<Turn> earlier, String toolResult) {
		if (step < 0 || step >= trace.size()) {
			throw new IllegalArgumentException("No step " + step + " in this run");
		}
		ForjaEvent chosen = trace.get(step);
		boolean modelStep = chosen.type().equals("model.started");
		boolean toolStep = chosen.type().equals("tool.started") && !Boolean.TRUE.equals(chosen.data().get("auto"));
		if (!top(chosen) || !(modelStep || toolStep)) {
			throw new IllegalArgumentException("Not a model or tool call of this agent: step " + step);
		}
		Map<String, Object> started = trace.get(0).data();
		// a replay keeps the conversation it started from: replaying it again starts there too
		List<Turn> prefix = turns(started.get("prefix"));
		boolean replayed = !prefix.isEmpty();
		List<Turn> root = replayed ? prefix : earlier;
		String first = replayed ? string(started.get("replayInput")) : string(started.get("input"));
		String input = first;
		List<Turn> history = attempt(root, replayed ? null : first);
		int calls = countCalls(history);
		Exchange current = null;
		Exchange target = null;
		boolean skipAuto = false;
		for (int i = 0; i < trace.size(); i++) {
			ForjaEvent e = trace.get(i);
			if (!top(e)) {
				continue;
			}
			Map<String, Object> d = e.data();
			switch (e.type()) {
				case "model.started" -> {
					if (current != null) {
						history.add(current.turn());
						if (current == target) {
							return finish(runId, step, input, history, calls, target, toolResult);
						}
						current = null;
					}
					if (i == step) {
						return new Plan(runId, step, input, history, calls, null, null);
					}
					calls++;
					current = new Exchange();
				}
				case "model.completed" -> {
					if (current != null) {
						current.text = string(d.get("text"));
					}
				}
				case "tool.started" -> {
					if (Boolean.TRUE.equals(d.get("auto"))) {
						skipAuto = true;
						continue;
					}
					if (current == null) {
						current = new Exchange();
					}
					current.calls.add(new String[] { "replay-" + i, string(d.get("name")), string(d.get("arguments")), null });
					if (i == step) {
						target = current;
						current.chosen = current.calls.size() - 1;
					}
				}
				case "tool.completed", "tool.failed" -> {
					if (Boolean.TRUE.equals(d.get("auto")) || skipAuto) {
						skipAuto = false;
						continue;
					}
					if (current != null) {
						current.result(string(d.get("name")), e.type().equals("tool.failed")
								? "Error: " + string(d.get("error")) : resultOf(d));
					}
				}
				case "repair", "model.escalated" -> {
					String kind = string(d.get("kind"));
					boolean restart = e.type().equals("model.escalated") || kind.equals("must-use")
							|| kind.equals("schema");
					if (!restart) {
						continue;
					}
					if (current != null && current == target) {
						history.add(current.turn());
						return finish(runId, step, input, history, calls, target, toolResult);
					}
					// a new attempt: the conversation starts over from its own input
					current = null;
					if (e.type().equals("model.escalated")) {
						input = first;
						history = attempt(root, replayed ? null : first);
					}
					else {
						input = d.get("retry") instanceof String retry ? retry : first;
						history = attempt(root, input);
					}
					calls = countCalls(history);
				}
				default -> {
				}
			}
		}
		if (current != null && current == target) {
			history.add(current.turn());
			return finish(runId, step, input, history, calls, target, toolResult);
		}
		throw new IllegalArgumentException("Could not rebuild step " + step + " from the trace");
	}

	private static Plan finish(String runId, int step, String input, List<Turn> history, int calls, Exchange target,
			String toolResult) {
		String[] chosen = target.calls.get(target.chosen);
		if (toolResult != null) {
			Turn last = history.remove(history.size() - 1);
			List<Call> edited = new ArrayList<>(last.calls());
			Call c = edited.get(target.chosen);
			edited.set(target.chosen, new Call(c.id(), c.name(), c.arguments(), toolResult));
			history.add(new Turn(last.role(), last.text(), edited));
		}
		return new Plan(runId, step, input, history, calls, chosen[1], toolResult);
	}

	/**
	 * The turns of the conversation before {@code run}: its earlier runs in the same session,
	 * as the user's message and the answer, the last {@code max} of them.
	 */
	public static List<Turn> earlierTurns(RunStore runs, RunStore.RunRecord run, int max) {
		if (run.session() == null || run.session().isBlank() || max <= 0) {
			return List.of();
		}
		List<RunStore.RunRecord> before = runs.list(run.agent(), null, run.session(), 200)
			.stream()
			.filter(r -> r.startedAt() < run.startedAt() && "completed".equals(r.status()) && !r.id().equals(run.id()))
			.limit(max)
			.toList();
		List<Turn> out = new ArrayList<>();
		for (int i = before.size() - 1; i >= 0; i--) {
			out.add(Turn.user(before.get(i).input()));
			out.add(new Turn("assistant", before.get(i).output(), List.of()));
		}
		return out;
	}

	/**
	 * Whether the agent's mustUse tools passed in a run: the verdict of the last call to one of
	 * them (in the trace, else among the results a replay reused); null when the agent has none
	 * or none was called.
	 */
	public static Boolean mustUsePassed(List<ForjaEvent> trace, List<String> mustUse) {
		if (mustUse == null || mustUse.isEmpty()) {
			return null;
		}
		Boolean last = null;
		if (!trace.isEmpty()) {
			for (Turn t : turns(trace.get(0).data().get("prefix"))) {
				for (Call c : t.calls()) {
					if (mustUse.contains(c.name())) {
						last = AgentRunner.passed(c.result());
					}
				}
			}
		}
		for (ForjaEvent e : trace) {
			if (!top(e) || !mustUse.contains(string(e.data().get("name")))) {
				continue;
			}
			if (e.type().equals("tool.completed")) {
				last = Boolean.TRUE.equals(e.data().get("ok")) || (e.data().get("ok") == null && AgentRunner.passed(resultOf(e.data())));
			}
			else if (e.type().equals("tool.failed")) {
				last = false;
			}
		}
		return last;
	}

	/** The rebuilt conversation as Spring AI messages. */
	public static List<Message> messages(List<Turn> turns) {
		List<Message> out = new ArrayList<>();
		for (Turn t : turns) {
			if (t.role().equals("user")) {
				out.add(new UserMessage(t.text()));
				continue;
			}
			List<AssistantMessage.ToolCall> calls = t.calls()
				.stream()
				.map(c -> new AssistantMessage.ToolCall(c.id(), "function", c.name(), c.arguments()))
				.toList();
			out.add(AssistantMessage.builder().content(t.text()).toolCalls(calls).build());
			if (!calls.isEmpty()) {
				out.add(ToolResponseMessage.builder()
					.responses(t.calls()
						.stream()
						.map(c -> new ToolResponseMessage.ToolResponse(c.id(), c.name(), c.result() == null ? "" : c.result()))
						.toList())
					.build());
			}
		}
		return out;
	}

	/** The agent with the instructions typed for the replay. */
	public static AgentSpec withInstructions(AgentSpec spec, String instructions) {
		if (instructions == null || instructions.isBlank()) {
			return spec;
		}
		return new AgentSpec(spec.name(), spec.description(), spec.models(), instructions, spec.language(), spec.tools(),
				spec.confirm(), spec.memory(), spec.mcp(), spec.knowledge(), spec.team(), spec.options());
	}

	/** The turns as plain maps, to keep with the replay's own trace. */
	public static List<Map<String, Object>> toData(List<Turn> turns) {
		return turns.stream().map(t -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("role", t.role());
			m.put("text", t.text());
			if (!t.calls().isEmpty()) {
				m.put("calls", t.calls().stream().map(c -> {
					Map<String, Object> cm = new LinkedHashMap<>();
					cm.put("id", c.id());
					cm.put("name", c.name());
					cm.put("arguments", c.arguments() == null ? "" : c.arguments());
					cm.put("result", c.result() == null ? "" : c.result());
					return cm;
				}).toList());
			}
			return m;
		}).toList();
	}

	@SuppressWarnings("unchecked")
	static List<Turn> turns(Object data) {
		if (!(data instanceof List<?> list)) {
			return List.of();
		}
		List<Turn> out = new ArrayList<>();
		for (Object o : list) {
			if (!(o instanceof Map<?, ?> m)) {
				continue;
			}
			List<Call> calls = new ArrayList<>();
			if (m.get("calls") instanceof List<?> cl) {
				for (Object c : cl) {
					Map<String, Object> cm = (Map<String, Object>) c;
					calls.add(new Call(string(cm.get("id")), string(cm.get("name")), string(cm.get("arguments")),
							string(cm.get("result"))));
				}
			}
			out.add(new Turn(string(m.get("role")), string(m.get("text")), calls));
		}
		return out;
	}

	/** Whether an event is a step of the agent itself, not of a teammate. */
	static boolean top(ForjaEvent e) {
		Object path = e.data().get("path");
		return path == null || "".equals(path);
	}

	/** The whole result when the trace line had to be cut short. */
	static String resultOf(Map<String, Object> d) {
		Object full = d.get("full");
		return full instanceof String s ? s : string(d.get("result"));
	}

	/** The conversation an attempt starts with: what came before, then its own input (when given). */
	private static List<Turn> attempt(List<Turn> root, String input) {
		List<Turn> out = new ArrayList<>(root);
		if (input != null) {
			out.add(Turn.user(input));
		}
		return out;
	}

	private static int countCalls(List<Turn> turns) {
		int start = 0;
		for (int i = turns.size() - 1; i >= 0; i--) {
			if (turns.get(i).role().equals("user")) {
				start = i;
				break;
			}
		}
		int n = 0;
		for (int i = start; i < turns.size(); i++) {
			if (turns.get(i).role().equals("assistant")) {
				n++;
			}
		}
		return n;
	}

	private static String string(Object o) {
		return o == null ? "" : String.valueOf(o);
	}

	private static long number(Object o) {
		return o instanceof Number n ? n.longValue() : 0;
	}

	/** One model call being rebuilt: its text and its tool calls ({id, name, arguments, result}). */
	private static final class Exchange {

		String text = "";

		final List<String[]> calls = new ArrayList<>();

		int chosen = -1;

		void result(String name, String result) {
			for (String[] c : this.calls) {
				if (c[3] == null && c[1].equals(name)) {
					c[3] = result;
					return;
				}
			}
		}

		Turn turn() {
			return new Turn("assistant", this.text,
					this.calls.stream().map(c -> new Call(c[0], c[1], c[2], c[3] == null ? "" : c[3])).toList());
		}

	}

}
