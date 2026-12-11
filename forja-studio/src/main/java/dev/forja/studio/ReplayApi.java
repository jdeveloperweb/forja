package dev.forja.studio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.run.Replay;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;

/**
 * Doing a past run again from one of its steps, with another model, other instructions or a
 * tool result edited by hand, and comparing the two runs from that step on.
 */
@RestController
@RequestMapping("/forja/api")
public class ReplayApi {

	private static final int MAX_EDIT = 200_000;

	private final RunStore runs;

	private final AgentRunner runner;

	private final AgentSpecStore agents;

	public ReplayApi(RunStore runs, AgentRunner runner, AgentSpecStore agents) {
		this.runs = runs;
		this.runner = runner;
		this.agents = agents;
	}

	/**
	 * The steps a run can be done again from, or why it cannot; the run it is a replay of, and
	 * the replays made of it.
	 */
	@GetMapping("/runs/{id}/replay")
	public Map<String, Object> steps(@PathVariable String id) {
		RunStore.RunWithTrace run = this.runs.get(id);
		String reason = Replay.unavailable(run);
		AgentSpec spec = run.run().agent() == null ? null : this.agents.find(run.run().agent()).orElse(null);
		if (reason == null && spec == null) {
			reason = "The agent " + run.run().agent() + " no longer exists.";
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("runId", id);
		out.put("agent", run.run().agent());
		out.put("available", reason == null);
		out.put("reason", reason == null ? "" : reason);
		out.put("model", run.run().model() == null ? "" : run.run().model());
		out.put("instructions", spec == null || spec.instructions() == null ? "" : spec.instructions());
		out.put("steps", Replay.steps(run.trace()));
		out.put("replayOf", this.runs.replayOf(id).map(link -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("runId", link.replayOf());
			m.put("step", link.step());
			m.put("changes", link.changes());
			try {
				m.put("number", number(this.runs.get(link.replayOf()).trace(), link.step()));
			}
			catch (IllegalArgumentException ex) {
				m.put("number", 0); // the original was cleared from the history
			}
			return m;
		}).orElse(null));
		List<Map<String, Object>> replays = new ArrayList<>();
		for (RunStore.ReplayLink link : this.runs.replaysOf(id)) {
			try {
				RunStore.RunRecord r = this.runs.get(link.runId()).run();
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("runId", link.runId());
				m.put("step", link.step());
				m.put("number", number(run.trace(), link.step()));
				m.put("changes", link.changes());
				m.put("startedAt", r.startedAt());
				m.put("status", r.status());
				m.put("model", r.model() == null ? "" : r.model());
				m.put("durationMs", r.durationMs());
				replays.add(m);
			}
			catch (IllegalArgumentException ex) {
				// the replay's run was cleared from the history
			}
		}
		out.put("replays", replays);
		return out;
	}

	/**
	 * Does run {@code id} again from {@code step}, streaming the new run like {@code /run}: its
	 * {@code run.started} carries the new run's id. Body: {@code step}, and optionally
	 * {@code model}, {@code instructions} and, for a tool step, {@code toolResult}.
	 */
	@PostMapping("/runs/{id}/replay")
	public SseEmitter replay(@PathVariable String id, @RequestBody ReplayBody body) {
		if (body == null || body.step() == null) {
			throw new IllegalArgumentException("Say which step to start from (step)");
		}
		RunStore.RunWithTrace run = this.runs.get(id);
		String reason = Replay.unavailable(run);
		if (reason != null) {
			throw new IllegalArgumentException(reason);
		}
		AgentSpec spec = this.agents.find(run.run().agent())
			.orElseThrow(() -> new IllegalArgumentException("The agent " + run.run().agent() + " no longer exists."));
		if (body.toolResult() != null && body.toolResult().length() > MAX_EDIT) {
			throw new IllegalArgumentException("The edited tool result is too long (max " + MAX_EDIT + " characters)");
		}
		if (body.toolResult() != null && !"tool.started".equals(run.trace().get(Math.max(0, Math.min(body.step(), run.trace().size() - 1))).type())) {
			throw new IllegalArgumentException("Only a tool step has a result to edit");
		}
		List<Replay.Turn> earlier = Replay.earlierTurns(this.runs, run.run(), spec.memory().turns());
		Replay.Plan plan = Replay.plan(id, run.trace(), body.step(), earlier, body.toolResult());
		String model = body.model() == null || body.model().isBlank() ? null : body.model().strip();
		String instructions = body.instructions() == null || body.instructions().isBlank()
				|| body.instructions().strip().equals(spec.instructions() == null ? "" : spec.instructions().strip())
				? null : body.instructions();
		SseEmitter emitter = new SseEmitter(0L);
		AgentRunner.Request request = new AgentRunner.Request(run.run().agent(), null, null, run.run().input(), List.of(),
				model, "studio");
		this.runner.startReplay(request, plan, instructions, sse(emitter));
		return emitter;
	}

	/**
	 * A replay next to the run it came from, from the step on: answer, status, time, tokens,
	 * tools called, whether the agent's mustUse passed, and both traces from there.
	 */
	@GetMapping("/runs/{id}/replay/compare")
	public Map<String, Object> compare(@PathVariable String id) {
		RunStore.ReplayLink link = this.runs.replayOf(id)
			.orElseThrow(() -> new IllegalArgumentException("Run " + id + " is not a replay"));
		RunStore.RunWithTrace replay = this.runs.get(id);
		RunStore.RunWithTrace original = this.runs.get(link.replayOf());
		List<String> mustUse = this.agents.find(original.run().agent())
			.map(s -> s.options().mustUse() == null ? List.<String>of() : s.options().mustUse())
			.orElse(List.of());
		int step = from(original.trace(), link.step());
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("step", link.step());
		out.put("changes", link.changes());
		out.put("mustUse", mustUse);
		Replay.Step chosen = Replay.steps(original.trace()).stream().filter(s -> s.step() == link.step()).findFirst().orElse(null);
		out.put("chosen", chosen);
		out.put("number", number(original.trace(), link.step()));
		out.put("original", side(original, original.trace().subList(step, original.trace().size()), mustUse));
		out.put("replay", side(replay, replay.trace(), mustUse));
		return out;
	}

	/** One side of the comparison: the numbers of the events from the step on. */
	private static Map<String, Object> side(RunStore.RunWithTrace run, List<ForjaEvent> after, List<String> mustUse) {
		RunStore.RunRecord r = run.run();
		int in = 0;
		int out = 0;
		int modelCalls = 0;
		List<String> tools = new ArrayList<>();
		long first = after.isEmpty() ? 0 : after.get(0).t();
		long last = first;
		for (ForjaEvent e : after) {
			last = Math.max(last, e.t());
			Object path = e.data().get("path");
			boolean top = path == null || "".equals(path);
			if (e.type().equals("model.completed")) {
				in += number(e.data().get("promptTokens"));
				out += number(e.data().get("completionTokens"));
				if (top) {
					modelCalls++;
				}
			}
			else if (e.type().equals("tool.started") && top) {
				tools.add(String.valueOf(e.data().get("name")));
			}
		}
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("runId", r.id());
		m.put("status", r.status());
		m.put("output", r.output() == null ? "" : r.output());
		m.put("error", r.error() == null ? "" : r.error());
		m.put("model", r.model() == null ? "" : r.model());
		m.put("startedAt", r.startedAt());
		m.put("ms", Math.max(0, last - first));
		m.put("promptTokens", in);
		m.put("completionTokens", out);
		m.put("modelCalls", modelCalls);
		m.put("tools", tools);
		m.put("repairs", (int) after.stream().filter(e -> e.type().equals("repair") || e.type().equals("model.escalated")).count());
		m.put("mustUsePassed", Replay.mustUsePassed(run.trace(), mustUse));
		m.put("trace", after);
		return m;
	}

	/**
	 * Where the original's events stop being shared with the replay: at a model step, the step
	 * itself; at a tool step, the next model call (that tool's own run was reused, not redone).
	 */
	private static int from(List<ForjaEvent> trace, int step) {
		if (step >= trace.size()) {
			return trace.size();
		}
		if (!trace.get(step).type().equals("tool.started")) {
			return step;
		}
		for (int i = step + 1; i < trace.size(); i++) {
			ForjaEvent e = trace.get(i);
			Object path = e.data().get("path");
			boolean top = path == null || "".equals(path);
			if (top && (e.type().equals("model.started") || e.type().equals("repair") || e.type().equals("model.escalated")
					|| e.type().startsWith("run."))) {
				return i;
			}
		}
		return trace.size();
	}

	/** Where a step is in the list of steps the Studio shows, counting from 1. */
	private static int number(List<ForjaEvent> trace, int step) {
		List<Replay.Step> steps = Replay.steps(trace);
		for (int i = 0; i < steps.size(); i++) {
			if (steps.get(i).step() == step) {
				return i + 1;
			}
		}
		return 0;
	}

	private static int number(Object o) {
		return o instanceof Number n ? n.intValue() : 0;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

	private static Consumer<ForjaEvent> sse(SseEmitter emitter) {
		return event -> {
			try {
				emitter.send(SseEmitter.event().name(event.type()).data(event));
				if (event.type().equals("run.completed") || event.type().equals("run.failed")) {
					emitter.complete();
				}
			}
			catch (IOException | IllegalStateException ex) {
				throw new IllegalStateException("viewer gone", ex);
			}
		};
	}

	/**
	 * @param step the index of a model or tool step in the run's trace
	 * @param model a model to use instead of the agent's
	 * @param instructions instructions to use instead of the agent's
	 * @param toolResult for a tool step, the result to hand to the model instead of the recorded one
	 */
	public record ReplayBody(Integer step, String model, String instructions, String toolResult) {
	}

}
