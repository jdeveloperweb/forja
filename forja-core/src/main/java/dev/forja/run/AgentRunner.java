package dev.forja.run;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.spring.streamsource.Source;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.ExecutionContextPropagation;
import org.springframework.ai.agent.RunEvent.RunCompletedEvent;
import org.springframework.ai.agent.RunEvent.RunFailedEvent;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.SelectionPolicy;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.ModelGraphAgentBuilder;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.model.ModelEvent.ModelCallCompletedEvent;
import org.springframework.ai.agent.model.ModelEvent.ModelCallFailedEvent;
import org.springframework.ai.agent.model.ModelEvent.ModelCallStartedEvent;
import org.springframework.ai.agent.model.ModelEvent.ModelFrameEvent;
import org.springframework.ai.agent.session.SessionFeature;
import org.springframework.ai.agent.tools.AgentTools;
import org.springframework.ai.agent.tools.ToolEvent.ToolCallCompletedEvent;
import org.springframework.ai.agent.tools.ToolEvent.ToolCallFailedEvent;
import org.springframework.ai.agent.tools.ToolEvent.ToolCallStartedEvent;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.frame.ChatModelFrame.ReasoningDelta;
import org.springframework.ai.chat.model.frame.ChatModelFrame.TextDelta;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.graph.Node;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import dev.forja.flow.Approvals;
import dev.forja.flow.FlowSpec;
import dev.forja.flow.FlowStore;
import dev.forja.knowledge.KnowledgeStore;
import dev.forja.knowledge.KnowledgeTools;
import dev.forja.mcp.McpConnections;
import dev.forja.memory.MemoryStore;
import dev.forja.memory.MemoryTools;
import dev.forja.model.OllamaModels;
import dev.forja.reliability.Confirmations;
import dev.forja.reliability.ToolCallRepair;
import dev.forja.reliability.ToolGuard;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;
import dev.forja.spec.AgentVersions;
import dev.forja.tool.ToolCatalog;
import dev.forja.vision.VisionTools;

/**
 * Turns agent and flow specs into running Spring AI Agents, and every step of a run into
 * a {@link ForjaEvent} that says which agent did what.
 * <p>
 * Agents are built again for each run: it is cheap, and it lets each run get its own
 * model (chosen by the router), its own recalled memories and its own attached images.
 * The conversation itself lives in a Spring AI Session, so it carries over between runs.
 * <ul>
 * <li>An agent with a {@code team} gets each teammate as a tool: Spring AI Agent runs the
 * teammate as a subagent, in a conversation of its own.</li>
 * <li>A flow is a {@link GraphAgent} whose nodes run agents one after the other, side by
 * side, or wait for a human.</li>
 * </ul>
 */
public class AgentRunner {

	private static final int MAX_TOOL_RESULT = 1500;

	/** The most of a tool result kept for a replay. */
	private static final int MAX_KEPT_RESULT = 200_000;

	/** The most of what a model wrote with its tool calls kept for a replay. */
	private static final int MAX_SAID = 8000;

	/** Tries an agent gets to make its mustUse tool pass before its answer is refused. */
	private static final int MUST_USE_ATTEMPTS = 3;

	private static final java.util.regex.Pattern TOOL_VERDICT = java.util.regex.Pattern
		.compile("(?m)^(Returned: \\(nothing|Returned:|Error\\b|Failed\\b|Does not load|Cannot run:|Loads\\.)");

	/**
	 * Whether a tool's text result says it worked. The last verdict line counts ("Returned:", "Loads.",
	 * or "Error", "Failed", "Does not load"); a run that returned nothing proves nothing. "Cannot run:"
	 * means the tool can never check that code (another language): the agent may answer, saying so.
	 */
	public static boolean passed(String result) {
		java.util.regex.Matcher m = TOOL_VERDICT.matcher(unquote(result));
		String last = null;
		while (m.find()) {
			last = m.group(1);
		}
		return last == null || last.equals("Returned:") || last.equals("Loads.") || last.equals("Cannot run:");
	}

	/** A tool's text comes back as a JSON string ("\"Returned: …\\n…\""): this gives the text itself. */
	static String unquote(String result) {
		if (result == null) {
			return "";
		}
		String r = result.strip();
		if (r.length() < 2 || r.charAt(0) != '"' || r.charAt(r.length() - 1) != '"') {
			return result;
		}
		StringBuilder out = new StringBuilder(r.length());
		for (int i = 1; i < r.length() - 1; i++) {
			char c = r.charAt(i);
			if (c != '\\' || i + 1 >= r.length() - 1) {
				out.append(c);
				continue;
			}
			char e = r.charAt(++i);
			switch (e) {
				case 'n' -> out.append('\n');
				case 't' -> out.append('\t');
				case 'r' -> out.append('\r');
				case 'u' -> {
					if (i + 4 < r.length() - 1) {
						out.append((char) Integer.parseInt(r.substring(i + 1, i + 5), 16));
						i += 4;
					}
				}
				default -> out.append(e);
			}
		}
		return out.toString();
	}

	private static String clip(String s, int n) {
		return s == null ? "" : s.length() > n ? s.substring(0, n) + "…" : s;
	}

	private static final int MAX_DEPTH = 3;

	private final AgentSpecStore specs;

	private final FlowStore flows;

	private final OllamaModels models;

	private final ToolCatalog catalog;

	private final McpConnections mcp;

	private final MemoryStore memory;

	private final KnowledgeStore knowledge;

	private final RunStore runs;

	private final Confirmations confirmations;

	private final Approvals approvals;

	private final SessionService sessions;

	private final ZoneId zone;

	private String embeddingModel;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

	private final Map<String, AgentRun<String>> active = new ConcurrentHashMap<>();

	/** How long the human step of a flow waits for an answer before the run stops. */
	static final Duration APPROVAL_WAIT = Duration.ofHours(24);

	/** Runs still going, with every event so far, so a viewer that left can come back. */
	private final Map<String, Live> live = new ConcurrentHashMap<>();

	/** Who else sees every event of every run (telemetry): never slows or breaks a run. */
	private final List<RunListener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

	/** Every event of every run, as it happens. A listener that throws is ignored. */
	public void addListener(RunListener listener) {
		this.listeners.add(listener);
	}

	/** Sees the events of all runs. */
	@FunctionalInterface
	public interface RunListener {

		/**
		 * @param startedAt when the run started (epoch ms): the event happened at {@code startedAt + event.t()}
		 */
		void onEvent(String runId, long startedAt, Request request, ForjaEvent event);

	}

	public AgentRunner(AgentSpecStore specs, FlowStore flows, OllamaModels models, ToolCatalog catalog,
			McpConnections mcp, MemoryStore memory, KnowledgeStore knowledge, RunStore runs,
			Confirmations confirmations, Approvals approvals, SessionService sessions, ZoneId zone) {
		this.specs = specs;
		this.flows = flows;
		this.models = models;
		this.catalog = catalog;
		this.mcp = mcp;
		this.memory = memory;
		this.knowledge = knowledge;
		this.runs = runs;
		this.confirmations = confirmations;
		this.approvals = approvals;
		this.sessions = sessions;
		this.zone = zone;
	}

	private AgentVersions versions;

	/** The version history: with it, clients get the published version of an agent. */
	public void setVersions(AgentVersions versions) {
		this.versions = versions;
	}

	/** The first moment of this month, where monthly budgets start counting. */
	public long monthStart() {
		return ZonedDateTime.now(this.zone).withDayOfMonth(1).toLocalDate().atStartOfDay(this.zone).toInstant().toEpochMilli();
	}

	/** What an agent's paid models cost this month. */
	public double spentThisMonth(String agent) {
		return this.runs.spentSince(agent, monthStart());
	}

	/** The embedding model used when an agent does not name one. */
	public void setEmbeddingModel(String embeddingModel) {
		this.embeddingModel = embeddingModel;
	}

	/** Runs in the background, streaming each step to {@code sink}. */
	public void start(Request request, Consumer<ForjaEvent> sink) {
		this.executor.submit(() -> run(request, sink, null));
	}

	/** Runs on the calling thread and returns once the run ended. */
	public Result run(Request request, Consumer<ForjaEvent> sink, Duration timeout) {
		return new Execution(request, sink).execute(timeout);
	}

	/**
	 * Does a run again from one of its steps (see {@link Replay}): the rebuilt conversation is
	 * handed to the model, which goes on from there. The new run is a run like any other, with
	 * its own trace, linked to the one it came from.
	 *
	 * @param request the agent, the original input, the model to use instead ({@code modelOverride})
	 * and the source
	 * @param instructions the agent's instructions to use instead of its own, or null
	 */
	public Result replay(Request request, Replay.Plan plan, String instructions, Consumer<ForjaEvent> sink,
			Duration timeout) {
		return new Execution(request, sink, plan, instructions).execute(timeout);
	}

	/** {@link #replay} in the background. */
	public void startReplay(Request request, Replay.Plan plan, String instructions, Consumer<ForjaEvent> sink) {
		this.executor.submit(() -> replay(request, plan, instructions, sink, null));
	}

	/** The runs going on right now, oldest first. */
	public List<Map<String, Object>> live() {
		return this.live.values()
			.stream()
			.sorted(java.util.Comparator.comparingLong(Live::startedAt))
			.map(l -> Map.<String, Object>of("runId", l.id(), "target", l.request().target(), "kind",
					l.request().flow() != null ? "flow" : "agent", "session",
					l.request().session() == null ? "" : l.request().session(), "input", l.request().text(),
					"startedAt", l.startedAt(), "source", String.valueOf(l.request().source())))
			.toList();
	}

	/**
	 * Replays every event of a run still going to {@code sink}, then streams the rest as they
	 * happen. False when the run is not going on any more: read it from the run store.
	 */
	public boolean follow(String runId, Consumer<ForjaEvent> sink) {
		Live run = this.live.get(runId);
		return run != null && run.subscribe(sink);
	}

	public boolean cancel(String runId) {
		AgentRun<String> run = this.active.get(runId);
		if (run != null) {
			run.cancel();
		}
		return run != null;
	}

	/** Executes an action a human approved, and tells the conversation about it. */
	public String confirm(String confirmationId, boolean approved) {
		Confirmations.Pending pending = this.confirmations.take(confirmationId);
		String note;
		String result;
		if (approved && pending.callback() != null) {
			result = pending.callback().call(pending.arguments());
			note = "[the user approved " + pending.tool() + " " + pending.arguments() + ". It was executed: " + result
					+ "]";
		}
		else {
			result = approved ? "This tool is no longer available." : "Cancelled.";
			note = "[the user declined " + pending.tool() + " " + pending.arguments() + ". It was not executed.]";
			if (!approved) {
				try {
					this.runs.markDeclined(confirmationId, pending.agent(), pending.tool());
				}
				catch (RuntimeException ex) {
					// a suggestion fewer, never a failed answer
				}
			}
		}
		if (pending.session() != null) {
			this.sessions.appendMessage(sessionKey(pending.agent(), pending.session()), new UserMessage(note));
		}
		return result;
	}

	/** Answers the human step of a flow. */
	public boolean approve(String approvalId, boolean approved, String comment) {
		return this.approvals.answer(approvalId, approved, comment);
	}

	/** The step a flow is waiting at for this approval; empty when it is not waiting any more. */
	public String approvalLabel(String approvalId) {
		return this.approvals.label(approvalId);
	}

	/** Answers the human step of a flow, saying who answered (it goes in the trace). */
	public boolean approve(String approvalId, boolean approved, String comment, String by) {
		return this.approvals.answer(approvalId, approved, comment, by);
	}

	public void forget(String agent, String session) {
		try {
			this.sessions.delete(sessionKey(agent, session));
		}
		catch (RuntimeException ex) {
			// nothing to forget
		}
	}

	static String sessionKey(String agent, String session) {
		return agent + ":" + session;
	}

	/**
	 * What to run: an {@code agent} or a {@code flow}.
	 *
	 * @param session the conversation to continue, or {@code null} for a one-off run
	 * @param modelOverride run the agent with this chat model instead of its own (the
	 * Crivo uses it to compare models)
	 * @param source who started the run: {@code studio}, {@code crivo}, {@code telegram}...
	 */
	public record Request(String agent, String flow, String session, String text, List<Media> images,
			String modelOverride, String source) {

		public Request {
			images = images == null ? List.of() : List.copyOf(images);
		}

		public static Request agent(String agent, String session, String text, List<Media> images, String source) {
			return new Request(agent, null, session, text, images, null, source);
		}

		public static Request flow(String flow, String text, String source) {
			return new Request(null, flow, null, text, List.of(), null, source);
		}

		public String target() {
			return this.flow != null ? this.flow : this.agent;
		}

		/** Crivo runs write their memories apart, so tests never pollute what an agent knows. */
		String memoryOwner(String agentName) {
			return "crivo".equals(this.source) ? agentName + "@crivo" : agentName;
		}

	}

	public record Result(RunStore.RunRecord record, List<ForjaEvent> trace) {

		public String output() {
			return this.record.output();
		}

		public boolean completed() {
			return "completed".equals(this.record.status());
		}

	}

	/** A run in progress: its events so far and who is watching. */
	private record Live(String id, Request request, long startedAt, List<ForjaEvent> events,
			List<Consumer<ForjaEvent>> viewers, boolean[] ended) {

		Live(String id, Request request, long startedAt) {
			this(id, request, startedAt, new ArrayList<>(), new ArrayList<>(), new boolean[1]);
		}

		synchronized boolean subscribe(Consumer<ForjaEvent> viewer) {
			if (this.ended[0]) {
				return false;
			}
			for (ForjaEvent e : this.events) {
				try {
					viewer.accept(e);
				}
				catch (RuntimeException ex) {
					return true; // left already
				}
			}
			this.viewers.add(viewer);
			return true;
		}

		synchronized void publish(ForjaEvent event, boolean last) {
			this.events.add(event);
			this.viewers.removeIf(v -> {
				try {
					v.accept(event);
					return false;
				}
				catch (RuntimeException ex) {
					return true; // the viewer left: the run goes on and is still recorded
				}
			});
			if (last) {
				this.ended[0] = true;
				this.viewers.clear();
			}
		}

	}

	private final class Execution {

		private final Request request;

		private final Consumer<ForjaEvent> sink;

		private final String runId = UUID.randomUUID().toString();

		private final long t0 = System.currentTimeMillis();

		private final List<ForjaEvent> trace = Collections.synchronizedList(new ArrayList<>());

		/** Path segment of a context (step id, teammate tool name) to the agent behind it. */
		private final Map<String, String> pathAgents = new ConcurrentHashMap<>();

		/** For each agent, the workbench block each of its tools comes from. */
		private final Map<String, Map<String, String>> blocks = new ConcurrentHashMap<>();

		private final Map<String, String> agentModels = new ConcurrentHashMap<>();

		private final Map<String, Long> modelStarted = new ConcurrentHashMap<>();

		/** When each model call wrote its first word: before it, the call waited and read. */
		private final Map<String, Long> firstWord = new ConcurrentHashMap<>();

		/** Time the models spent writing tokens, without waiting or reading: the honest tok/s. */
		private long writeMs;

		private final Map<String, Long> toolStarted = new ConcurrentHashMap<>();

		/** Every tool called in this run, by name: checked against the agent's mustUse. */
		private final Set<String> usedTools = ConcurrentHashMap.newKeySet();

		/**
		 * While the agent still owes a call to a mustUse tool, its words wait here: if it answers
		 * without the tool, they are dropped and it is asked again, so no client sees them.
		 */
		private volatile boolean holdText;

		/** options.answer: code — the words wait until the end, and only the code goes out. */
		private boolean codeOnly;

		private final List<Map.Entry<String, String>> held = Collections.synchronizedList(new ArrayList<>());

		/** The tools this agent must use before its answer counts (its options.mustUse). */
		private List<String> mustUse = List.of();

		/** The agent's toolsets: Forja calls a mustUse tool itself when the agent wrote code but did not run it. */
		private List<String> toolsets = List.of();

		/** The language the answer must be in, when known: repeated when the agent is asked again. */
		private String answerLanguage;

		/** How the last call to a mustUse tool went: null when none was made yet. */
		private volatile Boolean mustUseOk;

		/** What the last failing mustUse call said, to hand back to the agent when it is asked again. */
		private volatile String mustUseFeedback = "";

		private String topAgent;

		private long ttft;

		/** Wall time of the model calls, waiting included. */
		private long modelMs;

		private int promptTokens;

		private int completionTokens;

		private int modelCalls;

		private int toolCalls;

		private int toolErrors;

		private int repairs;

		/** What the hosted models of this run cost, when their providers have prices. */
		private double costUsd;

		private final Live live;

		/** Set when this run does another one again from one of its steps. */
		private final Replay.Plan plan;

		/** The instructions a replay uses instead of the agent's own, or null. */
		private final String replayInstructions;

		Execution(Request request, Consumer<ForjaEvent> sink) {
			this(request, sink, null, null);
		}

		Execution(Request request, Consumer<ForjaEvent> sink, Replay.Plan plan, String replayInstructions) {
			this.plan = plan;
			this.replayInstructions = replayInstructions;
			this.request = request;
			this.sink = sink == null ? e -> {
			} : sink;
			this.live = new Live(this.runId, request, this.t0);
			this.live.subscribe(this.sink);
			AgentRunner.this.live.put(this.runId, this.live);
		}

		Result execute(Duration timeout) {
			String model = null;
			String output = null;
			String error = null;
			String status = "failed";
			ScheduledFuture<?> deadline = null;
			try {
				Agent<String, String> agent;
				String sessionId = null;
				AgentSpec spec = null;
				List<String> ladder = List.of();
				if (this.request.flow() != null) {
					FlowSpec flow = AgentRunner.this.flows.find(this.request.flow())
						.orElseThrow(() -> new IllegalArgumentException("No flow named '" + this.request.flow() + "'"));
					this.topAgent = flow.name();
					model = "flow";
					emit("", "run.started", Map.of("runId", this.runId, "flow", flow.name(), "input",
							this.request.text(), "steps", flow.steps().stream().map(FlowSpec.Step::id).toList()));
					agent = buildFlow(flow);
				}
				else {
					// clients (APIs, triggers) get the published version; the Studio and the Crivo the draft
					AgentVersions.Version published = draftSource() || AgentRunner.this.versions == null ? null
							: AgentRunner.this.versions.published(this.request.agent()).orElse(null);
					spec = published != null ? AgentRunner.this.specs.parse(published.yaml())
							: AgentRunner.this.specs.get(this.request.agent());
					if (this.plan != null) {
						spec = Replay.withInstructions(spec, this.replayInstructions);
					}
					this.topAgent = spec.name();
					Map<String, Object> started = new LinkedHashMap<>(Map.of("runId", this.runId, "agent", spec.name(),
							"input", this.request.text(), "images", this.request.images().size(), "session",
							this.request.session() == null ? "" : this.request.session()));
					if (published != null) {
						started.put("version", published.version());
					}
					// what each step said and got back is in the trace: the run can be done again from a step
					started.put("history", Replay.FULL);
					if (this.plan != null) {
						started.put("replayOf", this.plan.of());
						started.put("replayStep", this.plan.step());
						started.put("replayInput", this.plan.input());
						started.put("prefix", Replay.toData(this.plan.history()));
						started.put("changes", replayChanges());
					}
					emit("", "run.started", started);
					if (timeout == null && spec.options().timeoutSeconds() != null) {
						timeout = Duration.ofSeconds(spec.options().timeoutSeconds());
					}
					model = chooseModel(spec);
					checkBudget(spec, model);
					agent = buildAgent(spec, model, 0, new HashSet<>(), true);
					this.mustUse = spec.options().mustUse() == null ? List.of() : spec.options().mustUse();
					this.codeOnly = spec.options().codeOnly();
					this.schema = spec.options().output();
					this.toolsets = spec.tools();
					this.answerLanguage = spec.answerLanguage(this.request.text());
					if (this.plan != null) {
						// reused tool results count for mustUse as they did in the run replayed
						for (Replay.Call call : this.plan.reused()) {
							if (this.mustUse.contains(call.name())) {
								this.usedTools.add(call.name());
								mustUseResult(call.name(), passed(call.result()), call.result());
							}
						}
					}
					if (this.request.session() != null) {
						sessionId = sessionKey(spec.name(), this.request.session());
					}
					boolean pinned = this.request.modelOverride() != null && !this.request.modelOverride().isBlank();
					String chosen = model;
					ladder = pinned ? List.of() : spec.models().fallback().stream().filter(m -> !m.equals(chosen)).toList();
				}

				String firstInput = this.plan != null ? this.plan.input() : this.request.text();
				if (!this.request.images().isEmpty()) {
					firstInput += "\n[attached: " + this.request.images().size() + " image(s)]";
				}
				List<String> mustUse = this.mustUse;
				for (int rung = 0;; rung++) {
					String input = firstInput;
					for (int attempt = 1;; attempt++) {
						this.holdText = this.codeOnly || this.schema != null
								|| (!mustUse.isEmpty() && !Boolean.TRUE.equals(this.mustUseOk));
						RunIdentification id = new RunIdentification(sessionId == null ? this.runId : sessionId,
								attempt == 1 && rung == 0 ? this.runId : this.runId + "-" + rung + "-" + attempt);
						try (AgentRun<String> run = agent.run(input, id)) {
							AgentRunner.this.active.put(this.runId, run);
							if (deadline == null && timeout != null) {
								deadline = AgentRunner.this.timer.schedule(() -> {
									this.timedOut = true;
									AgentRun<String> current = AgentRunner.this.active.get(this.runId);
									if (current != null) {
										current.cancel();
									}
								}, timeout.toMillis(), TimeUnit.MILLISECONDS);
							}
							Source<AgentEvent> events = run.events();
							while (events.receiveNext()) {
								AgentEvent event = events.next();
								if (event instanceof RunCompletedEvent completed) {
									output = String.valueOf(completed.result().output());
									status = "completed";
								}
								else if (event instanceof RunFailedEvent failed) {
									error = message(failed.error());
								}
								else {
									translate(event);
								}
							}
						}
						if (this.timedOut) {
							status = "failed";
							error = "Stopped after " + timeout.toSeconds() + " s: the agent's time limit (options.timeoutSeconds).";
							break;
						}
						if ("completed".equals(status) && !mustUse.isEmpty() && !Boolean.TRUE.equals(this.mustUseOk)) {
							// the answer only counts once the required tool ran and its last call passed
							String tools = String.join(" or ", mustUse);
							boolean never = this.mustUseOk == null;
							String dropped;
							synchronized (this.held) {
								dropped = this.held.stream().map(Map.Entry::getValue).collect(java.util.stream.Collectors.joining());
								this.held.clear();
							}
							if (dropped.isBlank() && output != null) {
								dropped = output;
							}
							// small models often write the code as the answer instead of calling the tool:
							// Forja runs that code itself, and a passing run lets the answer through
							if (never && runWrittenCode(dropped)) {
								synchronized (this.held) {
									this.held.clear();
									this.held.add(Map.entry("", dropped));
								}
								output = dropped;
							}
							else {
								never = this.mustUseOk == null;
								output = null;
								status = "failed";
								if (attempt >= MUST_USE_ATTEMPTS) {
									error = never
											? "Answered " + attempt + " times without calling " + tools + ": the answer was not accepted."
											: "The last " + tools + " call still failed after " + attempt + " tries: the answer was not accepted.";
									break;
								}
								synchronized (this) {
									this.repairs++;
								}
								input = this.request.text() + "\n\n" + (never
										? "[Forja] Your last answer did not call " + tools
												+ ". Your next reply must be a call to " + tools + ", not text: call it now, then answer only from its real result."
										: (this.autoRan ? "[Forja] You answered with code without calling " + tools + ", so Forja ran it and it failed:\n"
												: "[Forja] Your last " + tools + " call failed:\n") + clip(this.mustUseFeedback, 800)
												+ "\nFix it, call " + tools + " again with the fixed version, and answer only after"
												+ " it passes, showing exactly what passed.")
										+ (this.answerLanguage == null ? "" : " Answer in " + this.answerLanguage + ".");
								// what was dropped goes in the x-ray, so you can see why the answer did not count;
								// retry is the message the agent gets next, so a replay can rebuild this attempt
								emit("", "repair", Map.of("kind", "must-use", "detail", never
										? "answered without calling " + tools + ": asked again"
										: "last " + tools + " call failed: asked to fix it and run again", "dropped",
										clip(dropped.strip(), 600), "retry", input));
								status = "failed";
								continue;
							}
						}
						if ("completed".equals(status) && this.schema != null) {
							// options.output: the answer is JSON that matches the schema, or it is asked again
							String said;
							synchronized (this.held) {
								said = this.held.stream().map(Map.Entry::getValue).collect(java.util.stream.Collectors.joining());
								this.held.clear();
							}
							if (said.isBlank() && output != null) {
								said = output;
							}
							tools.jackson.databind.JsonNode json = JsonAnswer.find(said);
							List<String> problems = json == null ? List.of("the answer holds no JSON object or array")
									: JsonAnswer.check(json, this.schema);
							if (problems.isEmpty()) {
								output = JsonAnswer.write(json);
								this.held.add(Map.entry("", output));
							}
							else {
								output = null;
								status = "failed";
								if (attempt >= MUST_USE_ATTEMPTS) {
									error = "The answer did not match its JSON schema after " + attempt + " tries: "
											+ String.join("; ", problems.subList(0, Math.min(3, problems.size())));
									break;
								}
								synchronized (this) {
									this.repairs++;
								}
								input = this.request.text() + "\n\n[Forja] Your answer must be only JSON that matches this JSON Schema:\n"
										+ JsonAnswer.schemaText(this.schema) + "\nWhat was wrong: " + String.join("; ", problems)
										+ ". Reply with the corrected JSON only, no other text.";
								emit("", "repair", Map.of("kind", "schema", "detail",
										"answer did not match the JSON schema: asked again", "dropped",
										clip(said.strip(), 600), "problems", problems, "retry", input));
								continue;
							}
						}
						break;
					}
					if ("completed".equals(status) || this.timedOut || rung >= ladder.size()) {
						break;
					}
					// the model ladder: the run failed on this model, so it goes again one rung up
					String from = model;
					model = ladder.get(rung);
					try {
						checkBudget(spec, model);
					}
					catch (IllegalStateException ex) {
						error = error + " (" + ex.getMessage() + ")";
						break;
					}
					emit("", "model.escalated", Map.of("from", from, "to", model, "reason", error == null ? "" : clip(error, 300)));
					synchronized (this) {
						this.repairs++;
					}
					this.mustUseOk = null;
					this.mustUseFeedback = "";
					this.autoRan = false;
					this.held.clear();
					status = "failed";
					error = null;
					output = null;
					agent = buildAgent(spec, model, 0, new HashSet<>(), true);
				}
				if (this.codeOnly && "completed".equals(status) && output != null) {
					output = CodeAnswer.of(output);
					synchronized (this.held) {
						String path = this.held.isEmpty() ? "" : this.held.get(this.held.size() - 1).getKey();
						this.held.clear();
						this.held.add(Map.entry(path, output));
					}
				}
				releaseText();
			}
			catch (Exception ex) {
				if (error == null) {
					error = message(ex);
				}
				if (ex instanceof InterruptedException) {
					Thread.currentThread().interrupt();
				}
			}
			finally {
				AgentRunner.this.active.remove(this.runId);
				if (deadline != null) {
					deadline.cancel(false);
				}
			}
			if (!"completed".equals(status) && error == null) {
				error = "Cancelled or timed out";
				status = "cancelled";
			}
			long duration = System.currentTimeMillis() - this.t0;
			RunStore.RunRecord record = new RunStore.RunRecord(this.runId, this.request.target(),
					this.request.session(), model, this.request.text(), output, status, this.t0, duration, this.ttft,
					this.promptTokens, this.completionTokens, this.modelCalls, this.writeMs, this.toolCalls,
					this.toolErrors, this.repairs, error, this.request.source());
			Map<String, Object> end = new LinkedHashMap<>();
			end.put("runId", this.runId);
			end.put("status", status);
			end.put("output", output == null ? "" : output);
			end.put("error", error == null ? "" : error);
			end.put("model", model == null ? "" : model);
			end.put("durationMs", duration);
			end.put("ttftMs", this.ttft);
			end.put("promptTokens", this.promptTokens);
			end.put("completionTokens", this.completionTokens);
			end.put("modelCalls", this.modelCalls);
			end.put("toolCalls", this.toolCalls);
			end.put("repairs", this.repairs);
			if (this.costUsd > 0) {
				end.put("costUsd", this.costUsd);
			}
			end.put("tokensPerSecond", this.writeMs == 0 ? 0 : round(this.completionTokens * 1000.0 / this.writeMs));
			emit("", "completed".equals(status) ? "run.completed" : "run.failed", end);
			try {
				List<ForjaEvent> kept;
				synchronized (this.trace) {
					kept = this.trace.stream()
						.filter(e -> !e.type().equals("text") && !e.type().equals("reasoning"))
						.toList();
				}
				AgentRunner.this.runs.save(record, kept);
				if (this.plan != null) {
					AgentRunner.this.runs.saveReplay(this.runId, this.plan.of(), this.plan.step(), replayChanges());
				}
				if (this.costUsd > 0 && this.request.agent() != null) {
					AgentRunner.this.runs.recordSpend(this.runId, this.request.agent(), this.costUsd, this.t0);
				}
			}
			catch (RuntimeException ex) {
				// the answer matters more than its bookkeeping
			}
			AgentRunner.this.live.remove(this.runId);
			List<ForjaEvent> all;
			synchronized (this.trace) {
				all = List.copyOf(this.trace);
			}
			return new Result(record, all);
		}

		/**
		 * One agent, ready to run: its model, tools, MCP servers, memory, knowledge, eyes
		 * and teammates, wrapped by the reliability layer.
		 */
		private Agent<String, String> buildAgent(AgentSpec spec, String model, int depth, Set<String> visiting,
				boolean top) {
			if (depth > MAX_DEPTH || !visiting.add(spec.name())) {
				throw new IllegalStateException("Agent '" + spec.name()
						+ "' is part of a team loop or too deep a team (max " + MAX_DEPTH + ")");
			}
			this.agentModels.put(spec.name(), model);
			this.pathAgents.putIfAbsent(spec.name(), spec.name());
			EmbeddingModel embedding = AgentRunner.this.models.embeddingIfInstalled(
					spec.models().embedding() != null ? spec.models().embedding() : AgentRunner.this.embeddingModel);
			List<MemoryStore.Memory> recalled = top ? recall(spec, embedding) : List.of();
			Map<String, String> toolBlocks = new LinkedHashMap<>();
			Map<String, ToolCallback> tools = tools(spec, embedding, model, toolBlocks);
			if (AgentRunner.this.models.supportsTools(model)) {
				for (String mate : spec.team()) {
					AgentSpec mateSpec = AgentRunner.this.specs.get(mate);
					Agent<String, String> mateAgent = buildAgent(mateSpec, mateSpec.models().chat(), depth + 1,
							new HashSet<>(visiting), false);
					ToolCallback asTool = AgentTools.asToolCallback(mateAgent);
					tools.put(asTool.getToolDefinition().name(), asTool);
					toolBlocks.put(asTool.getToolDefinition().name(), "team:" + mate);
					this.pathAgents.put(asTool.getToolDefinition().name(), mate);
				}
			}
			this.blocks.put(spec.name(), toolBlocks);
			RunState state = new RunState(this.runId, this.request.session(), spec, model, toolBlocks,
					this.request.images());

			ChatModel chat = AgentRunner.this.models.chat(model, spec.options().temperature(),
					spec.options().contextWindow());
			if (top && this.plan != null) {
				// the replayed model calls already made count against the step budget
				state.modelCalls().set(this.plan.modelCalls());
			}
			ModelGraphAgentBuilder<String, String> builder = ModelGraphAgent.builder(ToolCallLoop.create(), chat)
				.name(spec.name())
				.description(spec.description() == null || spec.description().isBlank()
						? "The " + spec.name() + " agent" : spec.description())
				.instructions(instructions(spec, recalled, toolBlocks, top))
				.toolCallbacks(List.copyOf(tools.values()))
				.interceptor(new ToolCallRepair(state))
				.interceptor(new ToolGuard(state, AgentRunner.this.confirmations, tools))
				.attribute(Owner.KEY, c -> spec.name());
			if (top && this.plan != null) {
				builder.interceptor(new ReplayHistory(spec.name(), Replay.messages(this.plan.history()), this.plan.input()));
			}
			if (top && this.request.session() != null) {
				int turns = spec.memory().turns();
				builder.enable(new SessionFeature(AgentRunner.this.sessions, new TurnCountTrigger(turns),
						WindowCompactionStrategy.builder().lastTurns(turns).build()));
			}
			return builder.build();
		}

		/** A flow: one graph node per step, each running its agent as a subagent. */
		private Agent<String, String> buildFlow(FlowSpec flow) {
			if (flow.steps().isEmpty()) {
				throw new IllegalArgumentException("Flow '" + flow.name() + "' has no steps");
			}
			Map<String, String> outputs = new ConcurrentHashMap<>();
			outputs.put("input", this.request.text());
			List<Node<String, String>> nodes = new ArrayList<>();
			for (FlowSpec.Step step : flow.steps()) {
				nodes.add(switch (step.kind()) {
					case "parallel" -> parallelNode(step, outputs);
					case "approve" -> approveNode(step);
					default -> agentNode(step.id(), step, step.agent(), outputs);
				});
			}
			Graph.SequenceBuilder<String, String> sequence = Graph.sequence(nodes.get(0));
			for (int i = 1; i < nodes.size(); i++) {
				sequence = sequence.then(nodes.get(i));
			}
			return GraphAgent.builder(sequence.build()).name(flow.name()).build();
		}

		private Node<String, String> agentNode(String nodeId, FlowSpec.Step step, String agentName,
				Map<String, String> outputs) {
			AgentSpec spec = AgentRunner.this.specs.get(agentName);
			Agent<String, String> agent = buildAgent(spec, spec.models().chat(), 1, new HashSet<>(), false);
			this.pathAgents.put(nodeId, agentName);
			return AgentNodes.builder(nodeId)
				.inputType(String.class)
				.outputType(String.class)
				.action((String previous, ExecutionContext ctx) -> {
					String input = render(step.input(), outputs, previous);
					emit(ctx.getPath() + nodeId + "/", "step.started",
							Map.of("step", step.id(), "agent", agentName, "input", input, "model",
									spec.models().chat() == null ? "" : spec.models().chat()));
					String out = agent.nestedResult(input, ctx, nodeId, ExecutionContextPropagation.ISOLATED).output();
					outputs.put(nodeId, out == null ? "" : out);
					if (nodeId.equals(step.id())) {
						outputs.put(step.id(), out == null ? "" : out);
					}
					emit(ctx.getPath() + nodeId + "/", "step.completed",
							Map.of("step", step.id(), "agent", agentName, "output", out == null ? "" : out));
					return out;
				})
				.build();
		}

		private Node<String, String> parallelNode(FlowSpec.Step step, Map<String, String> outputs) {
			List<Node<String, String>> branches = new ArrayList<>();
			for (String agentName : step.agents()) {
				branches.add(agentNode(step.id() + "-" + agentName, step, agentName, outputs));
			}
			Node<String, String> parallel = AgentNodes.parallel(step.id(), branches, SelectionPolicy.<String>all(),
					(List<String> results) -> {
						StringBuilder joined = new StringBuilder();
						for (int i = 0; i < results.size(); i++) {
							joined.append("## ").append(step.agents().get(i)).append("\n")
								.append(results.get(i) == null ? "(no answer)" : results.get(i)).append("\n\n");
						}
						outputs.put(step.id(), joined.toString().strip());
						return joined.toString().strip();
					}, String.class);
			return parallel;
		}

		private Node<String, String> approveNode(FlowSpec.Step step) {
			return AgentNodes.builder(step.id())
				.inputType(String.class)
				.outputType(String.class)
				.action((String previous, ExecutionContext ctx) -> {
					String id = AgentRunner.this.approvals.open(step.id());
					emit(ctx.getPath(), "approve.required", Map.of("id", id, "step", step.id(), "question",
							step.question() == null ? "Continue?" : step.question(), "content", previous));
					// the person may leave and come back much later: the run waits for them
					Approvals.Answer answer = AgentRunner.this.approvals.await(id, APPROVAL_WAIT);
					emit(ctx.getPath(), "approve.answered",
							Map.of("step", step.id(), "approved", answer.approved(), "comment", answer.comment(), "by",
									answer.by(), "at", answer.at()));
					if (!answer.approved()) {
						throw new IllegalStateException("Stopped at '" + step.id() + "': "
								+ (answer.comment().isBlank() ? "not approved" : answer.comment()));
					}
					return answer.comment().isBlank() ? previous
							: previous + "\n\n[reviewer note] " + answer.comment();
				})
				.build();
		}

		/**
		 * The router: a small model reads the request first, and only the hard ones go to
		 * the big model. On a CPU, this is the difference between 5 and 50 seconds.
		 */
		private String chooseModel(AgentSpec spec) {
			if (this.request.modelOverride() != null && !this.request.modelOverride().isBlank()) {
				return this.request.modelOverride();
			}
			AgentSpec.Models m = spec.models();
			if (m.router() == null || m.router().isBlank() || m.reasoning() == null || m.reasoning().isBlank()) {
				return m.chat();
			}
			long start = System.currentTimeMillis();
			String decision;
			try {
				String answer = AgentRunner.this.models.chat(m.router(), 0.0, OllamaModels.DEFAULT_CONTEXT)
					.call(new Prompt(List.of(new SystemMessage("""
							You route requests for an assistant. Reply with one word only.
							SIMPLE: chit-chat, a single lookup or action, a short factual answer.
							HARD: multi-step planning, math, comparing options, long analysis or writing."""),
							new UserMessage(this.request.text()))))
					.getResult()
					.getOutput()
					.getText();
				decision = answer != null && answer.toUpperCase(Locale.ROOT).contains("HARD") ? "HARD" : "SIMPLE";
			}
			catch (RuntimeException ex) {
				decision = "SIMPLE";
			}
			String chosen = "HARD".equals(decision) ? m.reasoning() : m.chat();
			emit("", "route", Map.of("router", m.router(), "decision", decision, "model", chosen, "ms",
					System.currentTimeMillis() - start));
			return chosen;
		}

		private List<MemoryStore.Memory> recall(AgentSpec spec, EmbeddingModel embedding) {
			if (!spec.memory().longTerm() || spec.memory().recall() <= 0) {
				return List.of();
			}
			try {
				List<MemoryStore.Memory> found = AgentRunner.this.memory.search(this.request.memoryOwner(spec.name()),
						this.request.text(), spec.memory().recall(), embedding);
				if (!found.isEmpty()) {
					emit("", "memory.recalled",
							Map.of("items", found.stream().map(MemoryStore.Memory::text).toList()));
				}
				return found;
			}
			catch (RuntimeException ex) {
				emit("", "memory.recalled", Map.of("items", List.of(), "error", message(ex)));
				return List.of();
			}
		}

		private Map<String, ToolCallback> tools(AgentSpec spec, EmbeddingModel embedding, String model,
				Map<String, String> toolBlocks) {
			Map<String, ToolCallback> tools = new LinkedHashMap<>();
			if (!AgentRunner.this.models.supportsTools(model)) {
				emit(spec.name() + "/", "model.notools", Map.of("model", model, "message",
						model + " has no native tool calling: " + spec.name() + " runs as a plain chat model"));
				return tools;
			}
			for (String toolset : spec.tools()) {
				AgentRunner.this.catalog.callbacks(List.of(toolset))
					.forEach(t -> add(tools, toolBlocks, t, "tools:" + toolset));
			}
			for (AgentSpec.McpServer server : spec.mcp()) {
				List<ToolCallback> mcpTools = AgentRunner.this.mcp.tools(server);
				McpConnections.Connection connection = AgentRunner.this.mcp.connect(server);
				if (!connection.connected()) {
					emit(spec.name() + "/", "mcp.error",
							Map.of("server", server.name(), "error", String.valueOf(connection.error())));
				}
				mcpTools.forEach(t -> add(tools, toolBlocks, t, "mcp:" + server.name()));
			}
			String source = "run " + this.runId.substring(0, 8);
			if (spec.memory().longTerm()) {
				objects(new MemoryTools(AgentRunner.this.memory, this.request.memoryOwner(spec.name()), source,
						embedding))
					.forEach(t -> add(tools, toolBlocks, t, "memory"));
			}
			if (!spec.knowledge().isEmpty()) {
				objects(new KnowledgeTools(AgentRunner.this.knowledge, spec.knowledge(), embedding))
					.forEach(t -> add(tools, toolBlocks, t, "knowledge"));
			}
			if (spec.models().vision() != null && !spec.models().vision().isBlank()) {
				ChatModel vision = AgentRunner.this.models.chat(spec.models().vision(), 0.1, OllamaModels.DEFAULT_CONTEXT);
				objects(new VisionTools(vision, this.request.images()))
					.forEach(t -> add(tools, toolBlocks, t, "vision"));
			}
			return tools;
		}

		private String instructions(AgentSpec spec, List<MemoryStore.Memory> recalled, Map<String, String> toolBlocks,
				boolean top) {
			ZonedDateTime now = ZonedDateTime.now(AgentRunner.this.zone);
			StringBuilder out = new StringBuilder(spec.instructions() == null || spec.instructions().isBlank()
					? "You are a helpful assistant." : spec.instructions().strip());
			out.append("\n\nNow: ")
				.append(now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH))
				.append(", ")
				.append(now.toLocalDate())
				.append(' ')
				.append(now.toLocalTime().withSecond(0).withNano(0))
				.append(" (")
				.append(AgentRunner.this.zone)
				.append(").");
			if (!toolBlocks.isEmpty()) {
				out.append("\nWhen a tool can answer or act, call it instead of guessing. Only call tools that exist.");
			}
			if (!spec.team().isEmpty()) {
				out.append("\nYour team: ")
					.append(String.join(", ", spec.team()))
					.append(". Delegate a task to a teammate by calling the tool with its name, then use its answer.");
			}
			if (!recalled.isEmpty()) {
				out.append("\n\nWhat you remember about the user:");
				recalled.forEach(m -> out.append("\n- ").append(m.text()));
			}
			if (top && !this.request.images().isEmpty()) {
				out.append(toolBlocks.containsValue("vision")
						? "\n\nThe user attached image(s): call lookAtImage to see them before answering."
						: "\n\nThe user attached image(s), but you cannot see images: say so.");
			}
			// last, so even a small model still has it in mind when it writes the answer
			out.append("\n\n").append(spec.languageRule(this.request.text()));
			return out.toString();
		}

		/** A duration from Ollama's metadata (a Duration, or nanoseconds), in ms; -1 when absent. */
		private static long millis(Object value) {
			if (value instanceof java.time.Duration d) {
				return d.toMillis();
			}
			if (value instanceof Number n) {
				return n.longValue() / 1_000_000;
			}
			return -1;
		}

		/**
		 * Records how a call to a mustUse tool went. A failure holds the words that follow (the agent
		 * still owes a passing call); a pass lets them out.
		 */
		private void mustUseResult(String tool, boolean ok, String said) {
			if (!this.mustUse.contains(tool)) {
				return;
			}
			this.mustUseOk = ok;
			this.autoRan = false;
			if (ok) {
				releaseText();
			}
			else {
				String plain = unquote(said);
				// the verdict is at the end (wrong checks, the error): keep the end when it is long
				this.mustUseFeedback = plain.length() > 800 ? "…" + plain.substring(plain.length() - 800) : plain;
				this.holdText = true;
			}
		}

		/** options.output: the JSON Schema the answer must match, or null. */
		private Map<String, Object> schema;

		/** The agent's time limit ran out: the run was stopped, not cancelled by someone. */
		private volatile boolean timedOut;

		/** The Studio and the Crivo work on the draft; everyone else gets the published version. */
		private boolean draftSource() {
			String source = this.request.source();
			return source == null || source.equals("studio") || source.equals("crivo");
		}

		/** Refuses a paid model once the agent spent its monthly budget. */
		private void checkBudget(AgentSpec spec, String model) {
			Double budget = spec.options().monthlyBudgetUsd();
			if (budget == null || !AgentRunner.this.models.isRemote(model)) {
				return;
			}
			double spent = AgentRunner.this.runs.spentSince(spec.name(), monthStart());
			if (spent >= budget) {
				throw new IllegalStateException(String.format(Locale.ROOT,
						"Monthly budget reached: US$ %.2f of US$ %.2f spent on paid models this month (options.monthlyBudgetUsd)", spent, budget));
			}
		}

		/** Whether the last mustUse verdict came from code Forja ran on the agent's behalf. */
		private volatile boolean autoRan;

		/**
		 * The agent answered with code instead of calling its mustUse tool: when that tool takes
		 * the code (a {@code code} argument, like runCode), Forja runs the code written in the
		 * answer, shows the call in the trace, and records its verdict as if the agent had made it.
		 *
		 * @return whether the code ran and passed
		 */
		private boolean runWrittenCode(String answer) {
			String code = CodeAnswer.code(answer);
			if (code == null) {
				return false;
			}
			for (org.springframework.ai.tool.ToolCallback tool : AgentRunner.this.catalog.callbacks(this.toolsets)) {
				String name = tool.getToolDefinition().name();
				if (!this.mustUse.contains(name) || !tool.getToolDefinition().inputSchema().contains("\"code\"")) {
					continue;
				}
				String args = tools.jackson.databind.json.JsonMapper.shared().writeValueAsString(Map.of("code", code));
				synchronized (this) {
					this.toolCalls++;
					this.repairs++;
				}
				this.usedTools.add(name);
				emit("", "repair", Map.of("kind", "auto-run", "detail",
						"answered with code without calling " + name + ": Forja ran that code", "dropped", ""));
				long start = System.currentTimeMillis();
				emit("", "tool.started", Map.of("name", name, "arguments", args, "block", block(this.topAgent, name), "auto", true));
				String result;
				boolean ok;
				try {
					result = nullToEmpty(tool.call(args));
					ok = passed(result);
				}
				catch (RuntimeException ex) {
					result = message(ex);
					ok = false;
				}
				boolean hold = this.holdText;
				mustUseResult(name, ok, result);
				this.autoRan = true;
				this.holdText = hold;
				emit("", "tool.completed", Map.of("name", name, "block", block(this.topAgent, name), "ms",
						System.currentTimeMillis() - start, "ok", ok, "auto", true, "result",
						result.length() > MAX_TOOL_RESULT ? result.substring(0, MAX_TOOL_RESULT) + "…" : result));
				return ok;
			}
			return false;
		}

		/** What a replay changed from the run it came from, for the trace and the comparison. */
		private Map<String, Object> replayChanges() {
			Map<String, Object> changes = new LinkedHashMap<>();
			if (this.request.modelOverride() != null && !this.request.modelOverride().isBlank()) {
				changes.put("model", this.request.modelOverride());
			}
			if (this.replayInstructions != null && !this.replayInstructions.isBlank()) {
				changes.put("instructions", true);
			}
			if (this.plan.tool() != null) {
				changes.put("tool", this.plan.tool());
				if (this.plan.editedResult() != null) {
					changes.put("toolResult", clip(this.plan.editedResult(), 600));
				}
			}
			return changes;
		}

		/** The words held while a mustUse tool was owed go out, in order. */
		private void releaseText() {
			this.holdText = false;
			List<Map.Entry<String, String>> out;
			synchronized (this.held) {
				out = List.copyOf(this.held);
				this.held.clear();
			}
			out.forEach(e -> emit(e.getKey(), "text", Map.of("delta", e.getValue())));
		}

		private void translate(AgentEvent event) {
			long now = System.currentTimeMillis();
			String path = event.path() == null ? "" : event.path();
			String agent = agentOf(path);
			switch (event) {
				case ModelCallStartedEvent e -> {
					this.modelStarted.put(path, now);
					this.firstWord.remove(path);
					String model = this.agentModels.getOrDefault(agent, "");
					// cold means Ollama must first load it into memory: on a CPU box that is the slow part
					boolean warm;
					try {
						warm = AgentRunner.this.models.isRemote(model)
								|| AgentRunner.this.models.loadedModels().contains(model);
					}
					catch (RuntimeException ex) {
						warm = true;
					}
					emit(path, "model.started", Map.of("model", model, "warm", warm));
				}
				case ModelFrameEvent e when e.frame() instanceof TextDelta delta -> {
					this.firstWord.putIfAbsent(path, now);
					if (this.ttft == 0) {
						this.ttft = now - this.t0;
					}
					if (this.holdText) {
						this.held.add(Map.entry(path, delta.text()));
					}
					else {
						emit(path, "text", Map.of("delta", delta.text()));
					}
				}
				case ModelFrameEvent e when e.frame() instanceof ReasoningDelta delta -> emit(path, "reasoning",
						Map.of("delta", delta.text() == null ? "" : delta.text()));
				case ModelCallCompletedEvent e -> {
					long ms = now - this.modelStarted.getOrDefault(path, now);
					Usage usage = e.response() == null || e.response().getMetadata() == null ? null
							: e.response().getMetadata().getUsage();
					int in = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
					int out = usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
					// Ollama says how long it read the prompt and how long it wrote; the rest of the
					// wall time was waiting: in its queue behind other requests, or loading the model
					var meta = e.response() == null ? null : e.response().getMetadata();
					long readMs = meta == null ? -1 : millis(meta.get("prompt-eval-duration"));
					long writeMs = meta == null ? -1 : millis(meta.get("eval-duration"));
					boolean timed = readMs >= 0 && writeMs > 0;
					long waitMs = timed ? Math.max(0, ms - readMs - writeMs) : -1;
					Long first = this.firstWord.remove(path);
					long beforeMs = -1;
					if (!timed && first != null && now > first) {
						// streaming hides Ollama's timings: the first word splits waiting and reading from writing
						beforeMs = first - this.modelStarted.getOrDefault(path, first);
						writeMs = now - first;
						timed = true;
					}
					synchronized (this) {
						this.modelMs += ms;
						this.writeMs += timed ? writeMs : ms;
						this.modelCalls++;
						this.promptTokens += in;
						this.completionTokens += out;
					}
					AssistantMessage said = e.response() == null || e.response().getResult() == null ? null
							: e.response().getResult().getOutput();
					List<String> calls = said == null ? List.of()
							: said.getToolCalls().stream().map(AssistantMessage.ToolCall::name).toList();
					Map<String, Object> data = new HashMap<>();
					// what the model wrote with its calls: a replay hands it back to the model as it was
					data.put("text", said == null || said.getText() == null ? "" : clip(said.getText(), MAX_SAID));
					data.put("model", this.agentModels.getOrDefault(agent, ""));
					data.put("ms", ms);
					data.put("promptTokens", in);
					data.put("completionTokens", out);
					data.put("toolCalls", calls);
					Double cost = AgentRunner.this.models.cost(this.agentModels.getOrDefault(agent, ""), in, out);
					if (cost != null) {
						data.put("costUsd", cost);
						synchronized (this) {
							this.costUsd += cost;
						}
					}
					long speedMs = timed ? writeMs : ms;
					data.put("tokensPerSecond", speedMs == 0 ? 0 : round(out * 1000.0 / speedMs));
					if (timed && beforeMs >= 0) {
						data.put("beforeMs", beforeMs);
						data.put("writeMs", writeMs);
					}
					else if (timed) {
						data.put("waitMs", waitMs);
						data.put("readMs", readMs);
						data.put("writeMs", writeMs);
					}
					emit(path, "model.completed", data);
				}
				case ModelCallFailedEvent e -> emit(path, "model.failed", Map.of("error", message(e.error())));
				case ToolCallStartedEvent e -> {
					synchronized (this) {
						this.toolCalls++;
					}
					this.usedTools.add(e.name());
					if (!Boolean.FALSE.equals(this.mustUseOk)) {
						releaseText();
					}
					this.toolStarted.put(path + e.name(), now);
					emit(path, "tool.started",
							Map.of("name", e.name(), "arguments", nullToEmpty(e.arguments()), "block", block(agent, e.name())));
				}
				case ToolCallCompletedEvent e -> {
					String result = nullToEmpty(e.result());
					boolean ok = passed(result);
					mustUseResult(e.name(), ok, result);
					// "ok" is read from the whole result: the one in the trace may be cut short
					Map<String, Object> done = new LinkedHashMap<>(Map.of("name", e.name(), "block", block(agent, e.name()),
							"ms", now - this.toolStarted.getOrDefault(path + e.name(), now), "ok", ok, "result",
							result.length() > MAX_TOOL_RESULT ? result.substring(0, MAX_TOOL_RESULT) + "…" : result));
					if (result.length() > MAX_TOOL_RESULT) {
						// the whole result, so a replay hands the model exactly what it got
						done.put("full", clip(result, MAX_KEPT_RESULT));
					}
					emit(path, "tool.completed", done);
				}
				case ToolCallFailedEvent e -> {
					synchronized (this) {
						this.toolErrors++;
					}
					mustUseResult(e.name(), false, message(e.error()));
					emit(path, "tool.failed", Map.of("name", e.name(), "error", message(e.error())));
				}
				case RepairEvent e -> {
					synchronized (this) {
						this.repairs++;
					}
					emit(path, "repair", Map.of("kind", e.kind(), "detail", e.detail()));
				}
				case ConfirmationEvent e -> emit(path, "confirm.required",
						Map.of("id", e.id(), "tool", e.tool(), "arguments", nullToEmpty(e.arguments())));
				default -> {
				}
			}
		}

		/** The agent a context path belongs to: its deepest known segment, else the top agent. */
		private String agentOf(String path) {
			String[] segments = path.split("/");
			for (int i = segments.length - 1; i >= 0; i--) {
				String segment = segments[i];
				int bracket = segment.indexOf('[');
				if (bracket >= 0 && segment.endsWith("]")) {
					segment = segment.substring(bracket + 1, segment.length() - 1);
				}
				String agent = this.pathAgents.get(segment);
				if (agent != null) {
					return agent;
				}
			}
			return this.topAgent;
		}

		private String block(String agent, String tool) {
			Map<String, String> b = this.blocks.get(agent);
			return b == null ? "tools" : b.getOrDefault(tool, "tools");
		}

		private void add(Map<String, ToolCallback> tools, Map<String, String> blocks, ToolCallback tool, String block) {
			String name = tool.getToolDefinition().name();
			tools.put(name, tool);
			blocks.put(name, block);
		}

		private void emit(String path, String type, Map<String, Object> data) {
			Map<String, Object> withAgent = new LinkedHashMap<>(data);
			withAgent.putIfAbsent("agent", agentOf(path));
			withAgent.put("path", path);
			ForjaEvent event = new ForjaEvent(type, System.currentTimeMillis() - this.t0, withAgent);
			this.trace.add(event);
			for (RunListener listener : AgentRunner.this.listeners) {
				try {
					listener.onEvent(this.runId, this.t0, this.request, event);
				}
				catch (RuntimeException ex) {
					// telemetry is never worth a failed run
				}
			}
			this.live.publish(event, type.equals("run.completed") || type.equals("run.failed"));
		}

	}

	private static String render(String template, Map<String, String> outputs, String previous) {
		if (template == null || template.isBlank()) {
			return previous;
		}
		String text = template.replace("{{previous}}", previous == null ? "" : previous);
		for (Map.Entry<String, String> e : outputs.entrySet()) {
			text = text.replace("{{" + e.getKey() + "}}", e.getValue());
		}
		return text;
	}

	private static List<ToolCallback> objects(Object toolObject) {
		return List.of(MethodToolCallbackProvider.builder().toolObjects(toolObject).build().getToolCallbacks());
	}

	private static String message(Throwable ex) {
		Throwable root = ex;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		String m = root.getMessage();
		return m == null || m.isBlank() ? root.getClass().getSimpleName() : m;
	}

	private static String nullToEmpty(String s) {
		return s == null ? "" : s;
	}

	private static double round(double v) {
		return Math.round(v * 10) / 10.0;
	}

}
