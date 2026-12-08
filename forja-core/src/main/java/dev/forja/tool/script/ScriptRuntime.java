package dev.forja.tool.script;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.EnvironmentAccess;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.SourceSection;
import org.graalvm.polyglot.io.IOAccess;

import tools.jackson.databind.json.JsonMapper;

/**
 * Runs tools written in TypeScript. The types are stripped (Sucrase, inside the same engine),
 * then the JavaScript runs in a fresh sandboxed context per call: no files, no processes, no
 * Java classes, no threads. The only way out is the {@link ScriptHost} the tool is given.
 */
public class ScriptRuntime implements AutoCloseable {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final HostAccess ONLY_EXPORTED = HostAccess.newBuilder()
		.allowAccessAnnotatedBy(HostAccess.Export.class)
		.build();

	private final Engine engine = Engine.newBuilder("js")
		.option("engine.WarnInterpreterOnly", "false")
		.build();

	private final Source prelude = Source.newBuilder("js", resource("prelude.js"), "forja-prelude.js")
		.cached(true)
		.buildLiteral();

	private final Map<String, String> compiled = new ConcurrentHashMap<>();

	private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "forja-script-watchdog");
		t.setDaemon(true);
		return t;
	});

	private Context stripper;

	/** What a file declares: its description and its functions. */
	public record Declared(String description, List<Fn> tools) {
	}

	public record Fn(String name, String description, boolean approval, List<Param> params) {
	}

	public record Param(String name, String type, String description, boolean required,
			@com.fasterxml.jackson.annotation.JsonProperty("enum") List<String> enumValues,
			Map<String, Object> items) {
	}

	/** One call, with what the Studio shows when you try it. */
	public record Outcome(String result, String error, Integer line, List<String> logs, long ms) {

		public boolean ok() {
			return this.error == null;
		}

	}

	/** A script that does not compile or load, with the line it broke on when there is one. */
	public static class ScriptException extends IllegalArgumentException {

		private final Integer line;

		public ScriptException(String message, Integer line) {
			super(line == null ? message : message + " (line " + line + ")");
			this.line = line;
		}

		public Integer line() {
			return this.line;
		}

	}

	/** TypeScript to JavaScript: types out, lines kept where they were. */
	public String compile(String ts) {
		if (ts == null || ts.isBlank()) {
			throw new ScriptException("The tool has no code", null);
		}
		return this.compiled.computeIfAbsent(hash(ts), h -> strip(ts));
	}

	private synchronized String strip(String ts) {
		if (this.stripper == null) {
			this.stripper = sandbox().build();
			this.stripper.eval(Source.newBuilder("js", resource("sucrase.min.js"), "sucrase.js").buildLiteral());
		}
		try {
			return this.stripper.getBindings("js").getMember("__stripTypes").execute(ts).asString();
		}
		catch (PolyglotException ex) {
			// Sucrase says "Unexpected token (12:4)"
			var m = java.util.regex.Pattern.compile("\\((\\d+):(\\d+)\\)").matcher(String.valueOf(ex.getMessage()));
			throw new ScriptException("TypeScript: " + ex.getMessage(), m.find() ? Integer.valueOf(m.group(1)) : null);
		}
	}

	/** Loads the file without calling anything outside, and says what it declares. */
	public Declared declare(String name, String ts) {
		String js = compile(ts);
		try (Context ctx = sandbox().build()) {
			load(ctx, name, js, ScriptHost.inert());
			Declared d = JSON.readValue(ctx.getBindings("js").getMember("__declared").execute().asString(), Declared.class);
			if (d.tools().isEmpty()) {
				throw new ScriptException("The file declares no tool: add tool({ name, description, params, run })", null);
			}
			return d;
		}
		catch (PolyglotException ex) {
			throw new ScriptException(message(ex), line(ex));
		}
	}

	/** Calls one function of the file with the arguments the model gave, within the timeout. */
	public Outcome run(String name, String ts, String fn, String argsJson, ScriptHost host, Duration timeout) {
		long start = System.currentTimeMillis();
		List<String> logs = host.logs();
		String js;
		try {
			js = compile(ts);
		}
		catch (ScriptException ex) {
			return new Outcome(null, ex.getMessage(), ex.line(), logs, 0);
		}
		Context ctx = sandbox().build();
		ScheduledFuture<?> kill = this.watchdog.schedule(() -> {
			try {
				ctx.close(true);
			}
			catch (RuntimeException ignored) {
				// already closed
			}
		}, timeout.toMillis(), TimeUnit.MILLISECONDS);
		try {
			load(ctx, name, js, host);
			var bindings = ctx.getBindings("js");
			bindings.getMember("__start").execute(fn, argsJson == null || argsJson.isBlank() ? "{}" : argsJson);
			// promise reactions run when the call above returns; one more turn for chains
			ctx.eval("js", "void 0");
			String result = bindings.getMember("__finish").execute().asString();
			return new Outcome(result, null, null, logs, System.currentTimeMillis() - start);
		}
		catch (PolyglotException ex) {
			String error = ex.isCancelled() || ex.isInterrupted()
					? "Stopped after " + timeout.toSeconds() + " s: the tool took too long" : message(ex);
			return new Outcome(null, error, line(ex), logs, System.currentTimeMillis() - start);
		}
		catch (IllegalStateException ex) {
			return new Outcome(null, "Stopped after " + timeout.toSeconds() + " s: the tool took too long", null, logs,
					System.currentTimeMillis() - start);
		}
		finally {
			kill.cancel(false);
			try {
				ctx.close(true);
			}
			catch (RuntimeException ignored) {
				// already closed by the watchdog
			}
		}
	}

	private void load(Context ctx, String name, String js, ScriptHost host) {
		ctx.getBindings("js").putMember("__host", host);
		ctx.eval(this.prelude);
		ctx.eval(Source.newBuilder("js", js, name + ".ts").buildLiteral());
	}

	private Context.Builder sandbox() {
		return Context.newBuilder("js")
			.engine(this.engine)
			.allowHostAccess(ONLY_EXPORTED)
			.allowHostClassLookup(c -> false)
			.allowIO(IOAccess.NONE)
			.allowCreateThread(false)
			.allowCreateProcess(false)
			.allowNativeAccess(false)
			.allowPolyglotAccess(PolyglotAccess.NONE)
			.allowEnvironmentAccess(EnvironmentAccess.NONE)
			.option("js.console", "false")
			.option("js.load", "false")
			.option("js.print", "false");
	}

	static String message(PolyglotException ex) {
		String m = ex.getMessage() == null ? "The tool failed" : ex.getMessage();
		return m.startsWith("Error: ") ? m.substring(7) : m;
	}

	static Integer line(PolyglotException ex) {
		if (ex.isHostException()) {
			return null;
		}
		List<Integer> lines = new ArrayList<>();
		for (PolyglotException.StackFrame f : ex.getPolyglotStackTrace()) {
			SourceSection s = f.getSourceLocation();
			if (s != null && s.getSource() != null && s.getSource().getName().endsWith(".ts") && s.hasLines()) {
				lines.add(s.getStartLine());
			}
		}
		if (!lines.isEmpty()) {
			return lines.get(0);
		}
		SourceSection s = ex.getSourceLocation();
		return s != null && s.getSource() != null && s.getSource().getName().endsWith(".ts") && s.hasLines()
				? s.getStartLine() : null;
	}

	static String resource(String file) {
		try (InputStream in = ScriptRuntime.class.getResourceAsStream(file)) {
			if (in == null) {
				throw new IllegalStateException("Missing resource " + file);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static String hash(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Override
	public synchronized void close() {
		this.watchdog.shutdownNow();
		if (this.stripper != null) {
			this.stripper.close(true);
		}
		this.engine.close(true);
	}

}
