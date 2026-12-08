package dev.forja.tool.script;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.forja.model.OllamaModels;
import dev.forja.secret.Secrets;
import dev.forja.tool.ToolCatalog;

/**
 * Tools written in TypeScript: one {@code tools/<name>.ts} file is one toolset, each
 * {@code tool({...})} in it one function. Kept registered in the {@link ToolCatalog} as they
 * are saved and deleted, so agents pick them like any toolset written in Java.
 */
public class ScriptTools {

	private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	private static final int MAX_DEPTH = 4;

	private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

	private final Path dir;

	private final ScriptRuntime runtime;

	private final ToolCatalog catalog;

	private final Secrets secrets;

	private final JdbcClient jdbc;

	private final OllamaModels models;

	/** What failed to load at start, by file: shown in the Studio instead of being lost. */
	private final Map<String, String> broken = new ConcurrentHashMap<>();

	public record Script(String name, String code, String description, List<ScriptRuntime.Fn> tools, String error) {
	}

	public ScriptTools(Path dir, ScriptRuntime runtime, ToolCatalog catalog, Secrets secrets, JdbcClient jdbc,
			OllamaModels models) {
		this.dir = dir;
		this.runtime = runtime;
		this.catalog = catalog;
		this.secrets = secrets;
		this.jdbc = jdbc;
		this.models = models;
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		catalog.register("code-runner", "Run TypeScript or JavaScript in a sandbox, to check code", new CodeTools.Runner(this));
		catalog.register("toolsmith", "Write, try and save new tools for Forja agents (TypeScript)", new CodeTools.Smith(this));
		for (String name : names()) {
			try {
				register(name, read(name));
			}
			catch (RuntimeException ex) {
				this.broken.put(name, ex.getMessage());
			}
		}
	}

	/** How to write a tool, for a model: the rules, the globals and an example. */
	public static String guide() {
		return ScriptRuntime.resource("guide.md");
	}

	/** The types of the globals, for an editor or a model. */
	public static String types() {
		return ScriptRuntime.resource("forja.d.ts");
	}

	/** Asks a model to write (or fix) a tool file from a description. */
	public String draft(String description, String model, String current, String error) {
		StringBuilder p = new StringBuilder("Write a Forja tool file for this: ").append(description.strip());
		if (current != null && !current.isBlank()) {
			p.append("\n\nStart from this file and change only what is needed:\n```ts\n").append(current).append("\n```");
		}
		if (error != null && !error.isBlank()) {
			p.append("\n\nIt fails with: ").append(error).append("\nFix it.");
		}
		String answer = ask(p.toString(), model, guide());
		var m = Pattern.compile("```(?:ts|typescript|js|javascript)?\\s*\\n(.*?)```", Pattern.DOTALL).matcher(answer);
		return (m.find() ? m.group(1) : answer).strip() + "\n";
	}

	public ScriptRuntime runtime() {
		return this.runtime;
	}

	public List<String> names() {
		try (Stream<Path> files = Files.list(this.dir)) {
			return files.map(f -> f.getFileName().toString())
				.filter(f -> f.endsWith(".ts") && !f.endsWith(".d.ts"))
				.map(f -> f.substring(0, f.length() - 3))
				.filter(n -> NAME.matcher(n).matches())
				.sorted()
				.toList();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public List<Script> list() {
		List<Script> out = new ArrayList<>();
		for (String n : names()) {
			find(n).ifPresent(out::add);
		}
		return out;
	}

	public Optional<Script> find(String name) {
		Path f = file(name);
		if (!Files.exists(f)) {
			return Optional.empty();
		}
		String code = read(name);
		try {
			ScriptRuntime.Declared d = this.runtime.declare(name, code);
			return Optional.of(new Script(name, code, d.description(), d.tools(), null));
		}
		catch (RuntimeException ex) {
			return Optional.of(new Script(name, code, "", List.of(), ex.getMessage()));
		}
	}

	/** Checks the code without saving it: what it declares, or why it does not load. */
	public ScriptRuntime.Declared check(String name, String code) {
		ScriptRuntime.Declared d = this.runtime.declare(name == null || name.isBlank() ? "draft" : name, code);
		for (ScriptRuntime.Fn fn : d.tools()) {
			ensureFree(fn.name(), name);
		}
		return d;
	}

	public Script save(String name, String code) {
		validName(name);
		if (this.catalog.has(name) && !Files.exists(file(name))) {
			throw new IllegalArgumentException("There is already a toolset named '" + name + "': pick another name");
		}
		ScriptRuntime.Declared d = check(name, code);
		try {
			Files.writeString(file(name), code, StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.broken.remove(name);
		register(name, code, d);
		return new Script(name, code, d.description(), d.tools(), null);
	}

	public void delete(String name) {
		validName(name);
		try {
			if (Files.deleteIfExists(file(name))) {
				this.catalog.remove(name);
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.broken.remove(name);
	}

	/** Runs one function of the code given, saved or not: what the Studio's "Try it" does. */
	public ScriptRuntime.Outcome trial(String name, String code, String fn, String argsJson) {
		String ns = name == null || name.isBlank() ? "draft" : name;
		return this.runtime.run(ns, code, fn, argsJson, host(ns), TIMEOUT);
	}

	/** Calls any tool of this Forja by its function name, with JSON arguments. */
	public String callAny(String function, String argsJson) {
		ToolCallback cb = findCallback(function);
		if (cb == null) {
			throw new IllegalArgumentException("There is no tool named '" + function + "'");
		}
		int depth = DEPTH.get();
		if (depth >= MAX_DEPTH) {
			throw new IllegalStateException("Tools calling tools went " + MAX_DEPTH + " levels deep: stopping a loop");
		}
		DEPTH.set(depth + 1);
		try {
			return cb.call(argsJson == null || argsJson.isBlank() ? "{}" : argsJson);
		}
		finally {
			DEPTH.set(depth);
		}
	}

	public Map<String, String> broken() {
		return Map.copyOf(this.broken);
	}

	private ToolCallback findCallback(String function) {
		for (ToolCatalog.Entry e : this.catalog.toolsets()) {
			for (ToolCallback cb : e.callbacks()) {
				if (cb.getToolDefinition().name().equals(function)) {
					return cb;
				}
			}
		}
		return null;
	}

	/** A function name already used by another toolset would make agents call the wrong one. */
	private void ensureFree(String function, String ownName) {
		for (ToolCatalog.Entry e : this.catalog.toolsets()) {
			if (e.name().equals(ownName)) {
				continue;
			}
			for (ToolCallback cb : e.callbacks()) {
				if (cb.getToolDefinition().name().equals(function)) {
					throw new ScriptRuntime.ScriptException(
							"The toolset '" + e.name() + "' already has a tool named '" + function + "': rename yours", null);
				}
			}
		}
	}

	private void register(String name, String code) {
		register(name, code, this.runtime.declare(name, code));
	}

	private void register(String name, String code, ScriptRuntime.Declared d) {
		List<ToolCallback> callbacks = new ArrayList<>();
		for (ScriptRuntime.Fn fn : d.tools()) {
			callbacks.add(new ScriptTool(fn, input -> this.runtime.run(name, code, fn.name(), input, host(name), TIMEOUT)));
		}
		String description = d.description().isBlank() ? d.tools().get(0).description() : d.description();
		this.catalog.register(name, description, callbacks, "script");
	}

	/** For code an agent wrote and runs to check it: the web yes, keys and other tools no. */
	public ScriptHost sandboxHost(String ns) {
		return new ScriptHost(ns, n -> {
			throw new IllegalStateException("Code run by runCode cannot read keys: write a tool file for that");
		}, this.jdbc, (n, a) -> {
			throw new IllegalStateException("Code run by runCode cannot call tools");
		}, this::ask);
	}

	private ScriptHost host(String ns) {
		return new ScriptHost(ns, this.secrets::get, this.jdbc, this::callAny, this::ask);
	}

	private String ask(String prompt, String model, String system) {
		String m = model == null || model.isBlank() ? defaultModel() : model;
		var messages = new ArrayList<org.springframework.ai.chat.messages.Message>();
		if (system != null && !system.isBlank()) {
			messages.add(new SystemMessage(system));
		}
		messages.add(new UserMessage(prompt));
		var response = this.models.chat(m, 0.2, 8192).call(new Prompt(messages));
		return response.getResult() == null ? "" : response.getResult().getOutput().getText();
	}

	private String defaultModel() {
		return this.models.list()
			.stream()
			.filter(info -> info.provider() == null && info.capabilities().contains("completion"))
			.map(OllamaModels.ModelInfo::name)
			.filter(n -> !n.contains("embed"))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("ask(): no local model installed: pass { model: \"provider/model\" }"));
	}

	private String read(String name) {
		try {
			return Files.readString(file(name), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private Path file(String name) {
		validName(name);
		return this.dir.resolve(name + ".ts");
	}

	private static void validName(String name) {
		if (name == null || !NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("A tool file is named with lowercase letters, digits and dashes");
		}
	}

	/** For the Studio: the tools of a file, shown as the model sees them. */
	public static Map<String, Object> describe(ScriptRuntime.Fn fn) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", fn.name());
		m.put("description", fn.description());
		m.put("approval", fn.approval());
		m.put("params", fn.params());
		return m;
	}

}
