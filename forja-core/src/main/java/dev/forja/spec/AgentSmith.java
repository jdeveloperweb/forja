package dev.forja.spec;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import dev.forja.knowledge.KnowledgeStore;
import dev.forja.model.OllamaModels;
import dev.forja.tool.ToolCatalog;

/**
 * The {@code agentsmith} toolset: what an agent needs to create other agents. Each one has a
 * single responsibility and the tools to carry it out; the draft is checked against what is
 * really installed (models, toolsets, agents, knowledge bases) before it can be saved.
 */
public class AgentSmith {

	/** Tool names that usually change something outside, so they should ask for a "yes". */
	private static final Pattern ACTS = Pattern.compile(
			"^(save|send|create|delete|remove|update|post|pay|book|cancel|write|add|set|publish|submit|transfer|buy)[A-Z_]");

	/** Tool names that only read or calculate: approving each call would be pointless. */
	private static final Pattern READS = Pattern.compile(
			"^(get|list|find|search|read|look|lookup|fetch|check|convert|calc|calculate|count|show|describe|recall|now|today)([A-Z_]|$)");

	private static final String GUIDE = """
			# How to write a Forja agent

			An agent is one YAML file. It has ONE responsibility (one job, said in one sentence)
			and the tools it needs to do that job, nothing more. A small focused agent beats a
			big one that does everything: when a request has two different jobs, make two agents
			and, if they must work together, a third one that leads them with `team`.

			## Fields
			- name: lowercase letters, digits and dashes (e.g. support-tickets). Required.
			- description: one sentence, what it does, for people and for other agents. Required.
			- models.chat: an installed model that supports tools (see listModels). Required.
			- instructions: the system prompt, written as:
			  1. one line with the role and the responsibility ("You answer customer questions about orders.");
			  2. numbered steps, saying which tool to call for what;
			  3. short rules: what it must never do, when to ask the person, how to answer.
			  Name the tool functions exactly as listToolsets shows them.
			- language: auto (answers in the user's language). Keep auto unless asked otherwise.
			- tools: names of TOOLSETS from listToolsets (not function names).
			- confirm: FUNCTION names that change something outside (send, save, delete, pay...):
			  the person must approve each call. Put every such function here, and only those:
			  never a function that just reads, looks up or calculates.
			- team: other agents (from listAgents) this one can hand work to; each becomes a tool.
			- knowledge: knowledge bases (from listToolsets) it can search.
			- memory.longTerm: false for agents that do one task; true for personal assistants.
			- options.mustUse: functions it must call before answering, when answering without
			  them would be making things up (e.g. a lookup). One is enough to satisfy it.
			- options.temperature: 0.1 to 0.3 for agents that use tools.
			- options.maxSteps: 6 to 12.

			## Example
			```yaml
			name: order-status
			description: Answers where a customer's order is, from the order number.
			models:
			  chat: qwen2.5:7b
			instructions: |
			  You tell customers where their order is.
			  1. Ask for the order number if the message has none.
			  2. Call getOrder with it.
			  3. Answer in two short sentences: the status and the expected delivery date.
			  Never guess a status: if getOrder fails, say you could not find the order.
			language: auto
			tools: [orders]
			memory:
			  longTerm: false
			options:
			  temperature: 0.1
			  maxSteps: 6
			  mustUse: [getOrder]
			```

			## Rules
			- Use only models, toolsets, agents and knowledge bases that exist (list them first).
			- If the job needs a tool that does not exist, do not invent it: say which tool is
			  missing and that the toolsmith agent can write it; then create the agent only if it
			  can still do its job without that tool.
			- Check the YAML with checkAgent and fix every problem before saving.
			""";

	private final AgentSpecStore specs;

	private final ToolCatalog catalog;

	private final OllamaModels models;

	private final KnowledgeStore knowledge;

	public AgentSmith(AgentSpecStore specs, ToolCatalog catalog, OllamaModels models, KnowledgeStore knowledge) {
		this.specs = specs;
		this.catalog = catalog;
		this.models = models;
		this.knowledge = knowledge;
	}

	@Tool(description = "How to write a Forja agent: the fields, how to write its instructions, an example and the rules. Read it before writing one.")
	public String agentGuide() {
		return GUIDE;
	}

	@Tool(description = "Lists the models an agent can use, saying which ones can call tools.")
	public String listModels() {
		List<OllamaModels.ModelInfo> all = this.models.list();
		if (all.isEmpty()) {
			return "No models found: Ollama may be down.";
		}
		return all.stream()
			.filter(m -> !m.capabilities().contains("embedding") || m.capabilities().contains("tools"))
			.map(m -> "- " + m.name() + (m.parameters() == null || m.parameters().isBlank() ? "" : " (" + m.parameters() + ")")
					+ (m.capabilities().contains("tools") ? " · tools" : " · NO tools: cannot drive an agent")
					+ (m.provider() == null ? "" : " · paid, " + m.provider()))
			.collect(Collectors.joining("\n"));
	}

	@Tool(description = "Lists the toolsets an agent can be given, with their functions, and the knowledge bases it can search.")
	public String listToolsets() {
		StringBuilder out = new StringBuilder("Toolsets (put the toolset name in tools):\n");
		for (ToolCatalog.Entry e : this.catalog.toolsets()) {
			if (e.name().equals("agentsmith")) {
				continue;
			}
			out.append("- ").append(e.name()).append(": ").append(e.description()).append("\n");
			for (ToolCatalog.ToolInfo t : e.tools()) {
				out.append("    · ").append(t.name()).append(": ").append(firstSentence(t.description())).append("\n");
			}
		}
		List<KnowledgeStore.Base> bases = safeBases();
		out.append(bases.isEmpty() ? "No knowledge bases." : "Knowledge bases (put the name in knowledge): "
				+ bases.stream().map(KnowledgeStore.Base::name).collect(Collectors.joining(", ")));
		return out.toString();
	}

	@Tool(description = "Lists the agents that already exist, with what each one does. Use it to avoid duplicates and to pick a team.")
	public String listAgents() {
		return this.specs.list()
			.stream()
			.map(a -> "- " + a.name() + ": " + (a.description() == null ? "" : a.description()) + " [tools: "
					+ String.join(", ", a.tools()) + "]")
			.collect(Collectors.joining("\n"))
			.transform(t -> t.isBlank() ? "No agents yet." : t);
	}

	@Tool(description = "Reads the YAML of an existing agent.")
	public String readAgent(@ToolParam(description = "Agent name") String name) {
		try {
			return this.specs.find(name).map(this.specs::toYaml).orElse("No agent named " + name);
		}
		catch (RuntimeException ex) {
			return "Cannot read " + name + ": " + ex.getMessage();
		}
	}

	@Tool(description = "Checks an agent's YAML without saving it: says what is wrong (unknown model, toolset, function, agent...) or that it is ready to save.")
	public String checkAgent(@ToolParam(description = "The whole agent YAML") String yaml) {
		Check c = check(yaml);
		return c.report();
	}

	@Tool(description = "Saves a new agent: it shows up in the Studio and can be used right away. Only after checkAgent says it is ready. "
			+ "To change an agent that already exists, set replace to true.")
	public String saveAgent(@ToolParam(description = "The whole agent YAML") String yaml,
			@ToolParam(description = "true to overwrite an agent that already exists", required = false) Boolean replace) {
		Check c = check(yaml);
		if (!c.problems.isEmpty()) {
			return "Not saved. " + c.report();
		}
		boolean exists = this.specs.find(c.spec.name()).isPresent();
		if (exists && !Boolean.TRUE.equals(replace)) {
			return "Not saved: an agent named " + c.spec.name()
					+ " already exists. Pick another name, or call saveAgent with replace true to change it.";
		}
		if (c.spec.name().equals("agentsmith")) {
			return "Not saved: agentsmith cannot rewrite itself.";
		}
		this.specs.save(c.spec);
		return (exists ? "Updated" : "Saved") + " agents/" + c.spec.name() + ".yaml. Try it in the Playground: #/play/agent/"
				+ c.spec.name() + (c.warnings.isEmpty() ? "" : "\nNotes: " + String.join(" ", c.warnings));
	}

	/** The result of checking a draft: the spec when it parses, what blocks it and what is worth a look. */
	record Check(AgentSpec spec, List<String> problems, List<String> warnings) {

		String report() {
			StringBuilder out = new StringBuilder();
			if (this.problems.isEmpty()) {
				out.append("Ready to save: ").append(this.spec.name()).append(".");
			}
			else {
				out.append("Fix these and check again:");
				this.problems.forEach(p -> out.append("\n- ").append(p));
			}
			if (!this.warnings.isEmpty()) {
				out.append("\nWorth a look:");
				this.warnings.forEach(w -> out.append("\n- ").append(w));
			}
			return out.toString();
		}

	}

	Check check(String yaml) {
		List<String> problems = new ArrayList<>();
		List<String> warnings = new ArrayList<>();
		if (yaml == null || yaml.isBlank()) {
			return new Check(null, List.of("The yaml argument was empty: send the whole agent YAML."), warnings);
		}
		AgentSpec spec;
		try {
			spec = this.specs.parse(stripFence(yaml));
		}
		catch (RuntimeException ex) {
			String msg = String.valueOf(ex.getMessage()).lines().findFirst().orElse("");
			return new Check(null, List.of("The YAML does not load: " + msg), warnings);
		}
		if (spec.description() == null || spec.description().isBlank()) {
			problems.add("description is missing: one sentence saying what the agent does.");
		}
		if (spec.instructions() == null || spec.instructions().strip().length() < 40) {
			problems.add("instructions are missing or too short: the role, numbered steps naming the tools, and rules.");
		}

		// the model
		String chat = spec.models().chat();
		List<OllamaModels.ModelInfo> installed = safeModels();
		if (!installed.isEmpty()) {
			var model = installed.stream().filter(m -> m.name().equals(chat)).findFirst();
			if (model.isEmpty()) {
				problems.add("models.chat " + chat + " is not installed. Installed: "
						+ installed.stream().filter(m -> m.capabilities().contains("tools")).map(OllamaModels.ModelInfo::name)
							.collect(Collectors.joining(", ")));
			}
			else if (!model.get().capabilities().contains("tools") && !(spec.tools().isEmpty() && spec.team().isEmpty())) {
				problems.add("models.chat " + chat + " cannot call tools: pick one marked tools in listModels.");
			}
		}

		// toolsets and the functions they bring
		Set<String> functions = new LinkedHashSet<>();
		for (String t : spec.tools()) {
			if (t.equals("agentsmith")) {
				problems.add("tools: agentsmith is only for this agent; leave it out.");
			}
			else if (!this.catalog.has(t)) {
				var fn = this.catalog.toolsets().stream().filter(e -> e.tools().stream().anyMatch(i -> i.name().equals(t))).findFirst();
				problems.add("tools: " + t + (fn.isPresent() ? " is a function; put its toolset " + fn.get().name() + " instead."
						: " does not exist. Toolsets: " + this.catalog.toolsets().stream().map(ToolCatalog.Entry::name)
							.filter(n -> !n.equals("agentsmith")).collect(Collectors.joining(", "))
								+ ". If it is missing, the toolsmith agent can write it."));
			}
			else {
				this.catalog.toolsets().stream().filter(e -> e.name().equals(t)).findFirst()
					.ifPresent(e -> e.tools().forEach(i -> functions.add(i.name())));
			}
		}

		// the team
		for (String member : spec.team()) {
			if (member.equals(spec.name())) {
				problems.add("team: an agent cannot be on its own team.");
			}
			else if (this.specs.find(member).isEmpty()) {
				problems.add("team: there is no agent named " + member + " (see listAgents).");
			}
			else {
				functions.add(member);
			}
		}

		// knowledge bases
		Set<String> bases = safeBases().stream().map(KnowledgeStore.Base::name).collect(Collectors.toSet());
		for (String k : spec.knowledge()) {
			if (!bases.contains(k)) {
				problems.add("knowledge: there is no knowledge base named " + k + ".");
			}
		}
		Set<String> builtIn = new LinkedHashSet<>();
		if (!spec.knowledge().isEmpty()) {
			builtIn.add("searchKnowledge");
		}
		if (Boolean.TRUE.equals(spec.memory().longTerm())) {
			builtIn.addAll(List.of("remember", "recall"));
		}
		if (spec.models().vision() != null && !spec.models().vision().isBlank()) {
			builtIn.add("lookAtImage");
		}
		functions.addAll(builtIn);

		for (String f : spec.confirm()) {
			if (!functions.contains(f) && spec.mcp().isEmpty()) {
				problems.add("confirm: " + f + " is not a function of its tools. Functions: " + String.join(", ", functions));
			}
			else if (READS.matcher(f).find()) {
				problems.add("confirm: " + f + " only reads or calculates, it changes nothing: take it out of confirm, "
						+ "or the person has to approve every lookup.");
			}
		}
		for (String f : spec.options().mustUse()) {
			if (!functions.contains(f) && spec.mcp().isEmpty()) {
				problems.add("options.mustUse: " + f + " is not a function of its tools. Functions: " + String.join(", ", functions));
			}
		}
		for (String f : functions) {
			if (!builtIn.contains(f) && ACTS.matcher(f).find() && !spec.confirm().contains(f)) {
				warnings.add(f + " seems to change something: put it in confirm so the person approves each call.");
			}
		}
		if (spec.tools().isEmpty() && spec.team().isEmpty() && spec.knowledge().isEmpty() && spec.mcp().isEmpty()) {
			warnings.add("It has no tools: it can only talk. Fine for a writer or a reviewer, not for a task that needs data.");
		}
		if (this.specs.find(spec.name()).isPresent()) {
			warnings.add("An agent named " + spec.name() + " already exists: saving needs replace true, or pick another name.");
		}
		String text = spec.instructions() == null ? "" : spec.instructions();
		for (String f : functions) {
			if (!builtIn.contains(f) && !text.contains(f)) {
				warnings.add("The instructions never name " + f + ": say when to call it, small models follow that better.");
				break;
			}
		}
		return new Check(spec, problems, warnings);
	}

	private List<OllamaModels.ModelInfo> safeModels() {
		try {
			return this.models.list();
		}
		catch (RuntimeException ex) {
			return List.of();
		}
	}

	private List<KnowledgeStore.Base> safeBases() {
		try {
			return this.knowledge.bases();
		}
		catch (RuntimeException ex) {
			return List.of();
		}
	}

	/** Small models often wrap the YAML in a ```yaml fence inside the argument. */
	static String stripFence(String yaml) {
		String s = yaml.strip();
		if (s.startsWith("```")) {
			s = s.substring(s.indexOf('\n') + 1);
			int end = s.lastIndexOf("```");
			if (end >= 0) {
				s = s.substring(0, end);
			}
		}
		return s;
	}

	private static String firstSentence(String text) {
		if (text == null) {
			return "";
		}
		String s = text.strip();
		int dot = s.indexOf(". ");
		return dot > 0 ? s.substring(0, dot + 1) : s;
	}

}
