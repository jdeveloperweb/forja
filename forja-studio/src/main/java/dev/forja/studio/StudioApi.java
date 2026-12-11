package dev.forja.studio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MimeType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.forja.config.ForjaProperties;
import dev.forja.crivo.Crivo;
import dev.forja.flow.FlowSpec;
import dev.forja.flow.FlowStore;
import dev.forja.knowledge.KnowledgeStore;
import dev.forja.mcp.McpConnections;
import dev.forja.memory.MemoryStore;
import dev.forja.model.OllamaModels;
import dev.forja.reliability.Confirmations;
import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.ToolCatalog;

/**
 * The HTTP API behind the Studio. Runs stream their steps as Server-Sent Events.
 */
@RestController
@RequestMapping("/forja/api")
public class StudioApi {

	private final AgentSpecStore agents;

	private final FlowStore flows;

	private final OllamaModels models;

	private final ToolCatalog catalog;

	private final McpConnections mcp;

	private final MemoryStore memory;

	private final KnowledgeStore knowledge;

	private final RunStore runs;

	private final Confirmations confirmations;

	private final AgentRunner runner;

	private final Crivo crivo;

	private final ForjaProperties props;

	/** Read for the overview: whether a password or a client key is set, never their values. */
	@org.springframework.beans.factory.annotation.Autowired
	private org.springframework.core.env.Environment env;

	/** Who answered each approval, and the audit trail (absent when the Studio is used without its guard). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private Decisions decisions;

	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private Audit audit;

	private final AgentExport export;

	private final Bundle bundle;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	public StudioApi(AgentSpecStore agents, FlowStore flows, OllamaModels models, ToolCatalog catalog,
			McpConnections mcp, MemoryStore memory, KnowledgeStore knowledge, RunStore runs,
			Confirmations confirmations, AgentRunner runner, Crivo crivo, ForjaProperties props,
			dev.forja.tool.http.HttpTools httpTools, dev.forja.tool.script.ScriptTools scripts) {
		this.agents = agents;
		this.flows = flows;
		this.models = models;
		this.catalog = catalog;
		this.mcp = mcp;
		this.memory = memory;
		this.knowledge = knowledge;
		this.runs = runs;
		this.confirmations = confirmations;
		this.runner = runner;
		this.crivo = crivo;
		this.props = props;
		this.export = new AgentExport(agents, catalog);
		this.export.setKit(httpTools.store(), models::isRemote);
		this.export.setScripts(n -> scripts.names().contains(n) ? scripts.find(n).map(dev.forja.tool.script.ScriptTools.Script::code) : java.util.Optional.empty());
		this.bundle = new Bundle(props, agents, flows, crivo, httpTools, scripts);
	}

	// ---- everything at once: take it to another machine ----

	/** Agents, flows, tools and Crivo cases in one zip. Keys and history stay here. */
	@GetMapping("/bundle.zip")
	public ResponseEntity<byte[]> exportBundle() {
		String day = java.time.LocalDate.now().toString();
		return ResponseEntity.ok()
			.header("Content-Type", "application/zip")
			.header("Content-Disposition", "attachment; filename=\"forja-" + day + ".zip\"")
			.body(this.bundle.export());
	}

	/**
	 * Reads a bundle: with {@code apply=false} (the default) only says what it would do; with
	 * {@code apply=true} writes it, all or nothing.
	 */
	@PostMapping(path = "/bundle", consumes = "*/*")
	public Map<String, Object> importBundle(@RequestBody byte[] zip, @RequestParam(defaultValue = "false") boolean apply) {
		List<Bundle.Item> items = this.bundle.importZip(zip, apply);
		boolean valid = items.stream().noneMatch(i -> i.error() != null);
		Map<String, Object> out = new java.util.LinkedHashMap<>();
		out.put("valid", valid);
		out.put("applied", apply && valid);
		out.put("items", items);
		return out;
	}

	/** Everything the workbench palette needs, in one call. */
	@GetMapping("/overview")
	public Map<String, Object> overview() {
		Map<String, Object> out = new LinkedHashMap<>();
		boolean up = this.models.reachable();
		out.put("ollama", Map.of("url", this.props.ollamaUrl(), "reachable", up));
		out.put("models", this.models.list());
		out.put("toolsets", this.catalog.toolsets()
			.stream()
			.map(t -> Map.of("name", t.name(), "description", t.description(), "tools", t.tools(), "source", t.source() == null ? "code" : t.source()))
			.toList());
		out.put("agents", this.agents.list());
		out.put("flows", this.flows.list());
		out.put("knowledge", this.knowledge.bases());
		out.put("mcp", this.mcp.status()
			.stream()
			.map(c -> Map.of("name", c.name(), "connected", c.connected(), "tools", c.tools(), "error",
					c.error() == null ? "" : c.error()))
			.toList());
		out.put("embeddingModel", this.props.embeddingModel() == null ? "" : this.props.embeddingModel());
		out.put("webSearch", this.props.searxngUrl() != null && !this.props.searxngUrl().isBlank());
		out.put("access", Map.of("password", !this.env.getProperty("forja.password", "").isBlank(), "apiKey",
				!this.env.getProperty("forja.api-key", "").isBlank(), "publicUrl", this.env.getProperty("forja.public-url", "")));
		out.put("demo", "true".equals(this.env.getProperty("forja.demo", "")));
		return out;
	}

	// ---- agents ----

	@GetMapping("/agents/{name}")
	public Map<String, Object> agent(@PathVariable String name) {
		AgentSpec spec = this.agents.get(name);
		return Map.of("spec", spec, "yaml", this.agents.toYaml(spec));
	}

	@PutMapping("/agents/{name}")
	public Map<String, Object> saveAgent(@PathVariable String name, @RequestBody AgentSpec spec) {
		if (!name.equals(spec.name())) {
			this.agents.delete(name);
		}
		AgentSpec saved = this.agents.save(spec);
		return Map.of("spec", saved, "yaml", this.agents.toYaml(saved));
	}

	/** Shows the YAML of a spec being edited, without saving it. */
	@PostMapping("/agents/preview")
	public Map<String, Object> previewAgent(@RequestBody AgentSpec spec) {
		return Map.of("yaml", this.agents.toYaml(spec));
	}

	@PostMapping("/agents/parse")
	public AgentSpec parseAgent(@RequestBody Map<String, String> body) {
		return this.agents.parse(body.get("yaml"));
	}

	/** The agent as a project you can take anywhere: path to file content. */
	@GetMapping("/agents/{name}/export")
	public Map<String, String> exportAgent(@PathVariable String name, @RequestParam(defaultValue = "en") String lang) {
		return this.export.files(name, lang.startsWith("pt"));
	}

	@GetMapping("/agents/{name}/export.zip")
	public ResponseEntity<byte[]> exportZip(@PathVariable String name, @RequestParam(defaultValue = "en") String lang) {
		return ResponseEntity.ok()
			.header("Content-Type", "application/zip")
			.header("Content-Disposition", "attachment; filename=\"" + name + ".zip\"")
			.body(this.export.zip(name, lang.startsWith("pt")));
	}

	/**
	 * Asks an agent and waits for the answer: the plain way to call it from any other system.
	 * Body: {@code text}, optional {@code session}: the same session keeps the conversation and
	 * memories (use your customer's id); without one, each call stands alone.
	 */
	@PostMapping("/agents/{name}/ask")
	public Map<String, Object> ask(@PathVariable String name, @RequestBody Map<String, String> body) {
		String text = body.get("text");
		if (text == null || text.isBlank()) {
			throw new IllegalArgumentException("text is required");
		}
		// no session, no shared conversation: each call stands alone (one session per customer keeps theirs)
		String session = body.get("session");
		AgentRunner.Result result = this.runner.run(AgentRunner.Request.agent(name,
				session == null || session.isBlank() ? null : session, text, List.of(), "api"), event -> {
				}, java.time.Duration.ofMinutes(5));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("answer", result.output() == null ? "" : result.output());
		// an agent with options.output answers JSON that matched its schema: give it parsed too
		if (result.completed() && this.agents.find(name).map(a -> a.options().output() != null).orElse(false)) {
			var json = dev.forja.run.JsonAnswer.find(result.output());
			if (json != null) {
				out.put("data", json);
			}
		}
		if (!result.completed() && result.record().error() != null) {
			out.put("error", result.record().error());
		}
		out.put("status", result.record().status());
		out.put("runId", result.record().id());
		out.put("ms", result.record().durationMs());
		return out;
	}

	@DeleteMapping("/agents/{name}")
	public void deleteAgent(@PathVariable String name) {
		this.agents.delete(name);
	}

	// ---- flows ----

	@GetMapping("/flows/{name}")
	public Map<String, Object> flow(@PathVariable String name) {
		FlowSpec flow = this.flows.find(name).orElseThrow(() -> new IllegalArgumentException("No flow " + name));
		return Map.of("spec", flow, "yaml", this.flows.toYaml(flow));
	}

	@PutMapping("/flows/{name}")
	public Map<String, Object> saveFlow(@PathVariable String name, @RequestBody FlowSpec flow) {
		if (!name.equals(flow.name())) {
			this.flows.delete(name);
		}
		FlowSpec saved = this.flows.save(flow);
		return Map.of("spec", saved, "yaml", this.flows.toYaml(saved));
	}

	@DeleteMapping("/flows/{name}")
	public void deleteFlow(@PathVariable String name) {
		this.flows.delete(name);
	}

	// ---- runs ----

	/**
	 * Runs an agent or a flow, streaming each step. Body: {@code agent} or {@code flow},
	 * {@code text}, optional {@code session} and {@code images} (data URLs).
	 */
	@PostMapping("/run")
	public SseEmitter run(@RequestBody RunBody body) {
		SseEmitter emitter = new SseEmitter(0L);
		List<Media> images = new ArrayList<>();
		for (String dataUrl : body.images() == null ? List.<String>of() : body.images()) {
			images.add(media(dataUrl));
		}
		AgentRunner.Request request = body.flow() != null && !body.flow().isBlank()
				? AgentRunner.Request.flow(body.flow(), body.text(), "studio")
				: new AgentRunner.Request(body.agent(), null, body.session(), body.text(), images,
						body.model() == null || body.model().isBlank() ? null : body.model(), "studio");
		this.runner.start(request, sse(emitter, "run.completed", "run.failed"));
		return emitter;
	}

	@PostMapping("/runs/{id}/cancel")
	public Map<String, Object> cancel(@PathVariable String id) {
		return Map.of("cancelled", this.runner.cancel(id));
	}

	@GetMapping("/runs")
	public List<RunStore.RunRecord> runs(@RequestParam(required = false) String agent,
			@RequestParam(required = false) String source, @RequestParam(required = false) String session,
			@RequestParam(defaultValue = "50") int limit) {
		return this.runs.list(agent, source, session, Math.min(limit, 500));
	}

	/** The runs going on right now: a viewer that left can follow them again. */
	@GetMapping("/runs/live")
	public List<Map<String, Object>> liveRuns() {
		return this.runner.live();
	}

	/**
	 * Every event of a run still going, from its start, then the rest as they happen. A run
	 * that already ended sends {@code run.gone}: read it from {@code /runs/{id}}.
	 */
	@GetMapping("/runs/{id}/follow")
	public SseEmitter follow(@PathVariable String id) throws IOException {
		SseEmitter emitter = new SseEmitter(0L);
		if (!this.runner.follow(id, sse(emitter, "run.completed", "run.failed"))) {
			emitter.send(SseEmitter.event()
				.name("run.gone")
				.data(new ForjaEvent("run.gone", 0, Map.of("runId", id))));
			emitter.complete();
		}
		return emitter;
	}

	@GetMapping("/runs/{id}")
	public RunStore.RunWithTrace runDetail(@PathVariable String id) {
		return this.runs.get(id);
	}

	@GetMapping("/metrics")
	public List<RunStore.ModelStats> metrics(@RequestParam(required = false) String agent,
			@RequestParam(defaultValue = "168") int hours) {
		return this.runs.stats(agent, System.currentTimeMillis() - hours * 3_600_000L);
	}

	@GetMapping("/confirmations")
	public List<Map<String, Object>> confirmations() {
		return this.confirmations.list()
			.stream()
			.map(p -> Map.<String, Object>of("id", p.id(), "agent", p.agent(), "tool", p.tool(), "arguments",
					p.arguments(), "createdAt", p.createdAt()))
			.toList();
	}

	/** Answers an action waiting for a "yes"; the answer says who gave it and when. */
	@PostMapping("/confirmations/{id}")
	public Map<String, Object> confirm(@PathVariable String id, @RequestBody Map<String, Object> body) {
		boolean approved = Boolean.TRUE.equals(body.get("approved"));
		var pending = this.confirmations.list().stream().filter(p -> p.id().equals(id)).findFirst();
		String result = this.runner.confirm(id, approved);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("result", result);
		if (this.decisions != null) {
			Principal who = Principal.current();
			Decisions.Decision d = this.decisions.record(id, "confirm", pending.map(Confirmations.Pending::agent).orElse(""),
					pending.map(Confirmations.Pending::tool).orElse(""), approved, who, null);
			this.audit.record(who, approved ? "confirm.approved" : "confirm.declined", d.subject(), d.agent(), null);
			out.put("by", d.by());
			out.put("at", d.at());
		}
		return out;
	}

	@PostMapping("/approvals/{id}")
	public Map<String, Object> approve(@PathVariable String id, @RequestBody Map<String, Object> body) {
		boolean approved = Boolean.TRUE.equals(body.get("approved"));
		String comment = body.get("comment") == null ? "" : String.valueOf(body.get("comment"));
		Principal who = Principal.current();
		String step = this.decisions == null ? "" : this.runner.approvalLabel(id);
		boolean answered = this.runner.approve(id, approved, comment, who == null ? "" : who.name());
		if (answered && this.decisions != null) {
			Decisions.Decision d = this.decisions.record(id, "step", "", step, approved, who, comment);
			this.audit.record(who, approved ? "step.approved" : "step.rejected", step, comment.isBlank() ? null : comment, null);
			return Map.of("answered", true, "by", d.by(), "at", d.at());
		}
		return Map.of("answered", answered);
	}

	@DeleteMapping("/agents/{name}/sessions/{session}")
	public void forget(@PathVariable String name, @PathVariable String session) {
		this.runner.forget(name, session);
	}

	// ---- memory ----

	@GetMapping("/agents/{name}/memories")
	public List<MemoryStore.Memory> memories(@PathVariable String name) {
		return this.memory.list(name);
	}

	@PostMapping("/agents/{name}/memories")
	public MemoryStore.Memory addMemory(@PathVariable String name, @RequestBody Map<String, String> body) {
		return this.memory.save(name, body.get("text"), "added in the Studio",
				this.models.embeddingIfInstalled(embeddingFor(name)));
	}

	@PutMapping("/memories/{id}")
	public void updateMemory(@PathVariable long id, @RequestBody Map<String, String> body) {
		this.memory.update(id, body.get("text"));
	}

	@DeleteMapping("/memories/{id}")
	public void deleteMemory(@PathVariable long id) {
		this.memory.delete(id);
	}

	// ---- knowledge ----

	@GetMapping("/knowledge/{base}")
	public List<KnowledgeStore.Document> documents(@PathVariable String base) {
		return this.knowledge.documents(base);
	}

	@PostMapping("/knowledge/{base}")
	public Map<String, Object> ingest(@PathVariable String base, @RequestBody Map<String, String> body) {
		long start = System.currentTimeMillis();
		var embedding = this.models.embeddingIfInstalled(this.props.embeddingModel());
		int chunks = this.knowledge.ingest(base, body.get("document"), body.get("text"), embedding);
		return Map.of("chunks", chunks, "ms", System.currentTimeMillis() - start, "embedded", embedding != null);
	}

	@GetMapping("/knowledge/{base}/search")
	public List<KnowledgeStore.Hit> searchKnowledge(@PathVariable String base, @RequestParam String q) {
		return this.knowledge.search(base, q, 5, this.models.embeddingIfInstalled(this.props.embeddingModel()));
	}

	@DeleteMapping("/knowledge/{base}/{document}")
	public void deleteDocument(@PathVariable String base, @PathVariable String document) {
		this.knowledge.delete(base, document);
	}

	// ---- crivo ----

	@GetMapping("/crivo/{agent}")
	public Map<String, Object> crivo(@PathVariable String agent) {
		return Map.of("yaml", this.crivo.specText(agent), "leaderboard", this.crivo.leaderboard(agent));
	}

	@PutMapping("/crivo/{agent}")
	public void saveCrivo(@PathVariable String agent, @RequestBody Map<String, String> body) {
		this.crivo.saveSpecText(agent, body.get("yaml"));
	}

	@GetMapping("/crivo/{agent}/{model}")
	public List<Map<String, Object>> crivoCases(@PathVariable String agent, @PathVariable String model) {
		return this.crivo.cases(agent, model);
	}

	@PostMapping("/crivo/{agent}/run")
	public SseEmitter runCrivo(@PathVariable String agent, @RequestBody Map<String, List<String>> body) {
		SseEmitter emitter = new SseEmitter(0L);
		Consumer<ForjaEvent> sink = sse(emitter, "crivo.done", null);
		this.executor.submit(() -> {
			try {
				this.crivo.run(agent, body.getOrDefault("models", List.of()), sink);
			}
			catch (RuntimeException ex) {
				sink.accept(new ForjaEvent("crivo.done", 0, Map.of("error", String.valueOf(ex.getMessage()))));
			}
		});
		return emitter;
	}

	/** Turns a conversation into a case: the Playground's "Make it a test". */
	@PostMapping("/crivo/{agent}/cases")
	public Map<String, Object> addCrivoCase(@PathVariable String agent, @RequestBody CaseBody body) {
		String language = body.language() != null ? body.language() : dev.forja.spec.Languages.detect(body.input());
		boolean toolsPass = body.toolsPass() != null ? body.toolsPass()
				: !this.agents.get(agent).options().mustUse().isEmpty();
		String id = this.crivo.addCase(agent, body.input(), body.tools(), toolsPass, language);
		return Map.of("id", id);
	}

	/**
	 * Runs the Crivo and waits for the verdict: for scripts and CI. 200 when every model passed,
	 * 422 when one did not, with the failing cases and why. With no models, the agent's own.
	 */
	@PostMapping("/crivo/{agent}/check")
	public org.springframework.http.ResponseEntity<Map<String, Object>> checkCrivo(@PathVariable String agent,
			@RequestBody(required = false) Map<String, List<String>> body) {
		List<String> chosen = body == null ? List.of() : body.getOrDefault("models", List.of());
		if (chosen.isEmpty()) {
			AgentSpec spec = this.agents.get(agent);
			if (spec.models() == null || spec.models().chat() == null) {
				throw new IllegalArgumentException("Agent " + agent + " has no chat model: pass \"models\"");
			}
			chosen = List.of(spec.models().chat());
		}
		List<Crivo.ModelResult> results = this.crivo.run(agent, chosen, null);
		boolean ok = !results.isEmpty() && results.stream().allMatch(Crivo.ModelResult::ok);
		Map<String, Object> out = new java.util.LinkedHashMap<>();
		out.put("agent", agent);
		out.put("ok", ok);
		out.put("minScore", this.crivo.spec(agent).minScore());
		out.put("models", results);
		return org.springframework.http.ResponseEntity.status(ok ? 200 : 422).body(out);
	}

	public record CaseBody(String input, List<String> tools, Boolean toolsPass, String language) {
	}

	// ---- data ----

	@DeleteMapping("/data/{kind}")
	public Map<String, Object> clear(@PathVariable String kind, @RequestParam(required = false) String agent) {
		int removed = switch (kind) {
			case "runs" -> this.runs.clear(agent);
			case "memories" -> this.memory.clear(agent);
			case "knowledge" -> this.knowledge.clear(agent);
			case "crivo" -> this.crivo.clear(agent);
			default -> throw new IllegalArgumentException("Unknown data: " + kind);
		};
		return Map.of("removed", removed);
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

	@ExceptionHandler(RuntimeException.class)
	public ResponseEntity<Map<String, String>> failure(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
			.body(Map.of("error", String.valueOf(ex.getMessage())));
	}

	private String embeddingFor(String agent) {
		return this.agents.find(agent)
			.map(a -> a.models().embedding())
			.filter(e -> e != null && !e.isBlank())
			.orElse(this.props.embeddingModel());
	}

	private static Consumer<ForjaEvent> sse(SseEmitter emitter, String last, String lastToo) {
		return event -> {
			try {
				emitter.send(SseEmitter.event().name(event.type()).data(event));
				if (event.type().equals(last) || event.type().equals(lastToo)) {
					emitter.complete();
				}
			}
			catch (IOException | IllegalStateException ex) {
				throw new IllegalStateException("viewer gone", ex);
			}
		};
	}

	private static Media media(String dataUrl) {
		int comma = dataUrl.indexOf(',');
		String header = dataUrl.substring(5, comma);
		String mime = header.replace(";base64", "");
		byte[] bytes = Base64.getDecoder().decode(dataUrl.substring(comma + 1));
		return new Media(MimeType.valueOf(mime), new ByteArrayResource(bytes));
	}

	/** @param model try the agent with this chat model instead of its own (the Playground's lab) */
	public record RunBody(String agent, String flow, String session, String text, List<String> images, String model) {
	}

}
