package dev.forja.tool.script;

import java.time.Duration;
import java.util.stream.Collectors;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Two toolsets that let agents write code. {@code code-runner} runs a TypeScript snippet in
 * the sandbox, so a coding agent tries what it wrote before answering. {@code toolsmith}
 * writes, tries and saves new Forja tools: an agent that extends Forja itself.
 */
public final class CodeTools {

	private CodeTools() {
	}

	private static final java.util.regex.Pattern JAVA = java.util.regex.Pattern
		.compile("(?m)\\bpublic\\s+(static\\s+)?(class|void)\\b|System\\.out\\.print|^\\s*import\\s+java\\.|\\bString\\[\\]\\s+args");

	private static final java.util.regex.Pattern PYTHON = java.util.regex.Pattern
		.compile("(?m)^\\s*def\\s+\\w+\\s*\\(.*\\)\\s*:|^\\s*print\\s*\\(.*\\)\\s*$(?![\\s\\S]*[;{}])|^\\s*from\\s+\\w+\\s+import\\s|^if\\s+__name__\\s*==");

	private static final java.util.regex.Pattern CSHARP = java.util.regex.Pattern
		.compile("Console\\.Write(Line)?\\s*\\(|^\\s*using\\s+System\\s*;", java.util.regex.Pattern.MULTILINE);

	/** The language a snippet is written in, when it is clearly one the sandbox cannot run. */
	static String otherLanguage(String code) {
		if (JAVA.matcher(code).find()) {
			return "Java";
		}
		if (CSHARP.matcher(code).find()) {
			return "C#";
		}
		if (PYTHON.matcher(code).find()) {
			return "Python";
		}
		return null;
	}

	public static class Runner {

		private final ScriptTools scripts;

		Runner(ScriptTools scripts) {
			this.scripts = scripts;
		}

		@Tool(description = "Runs TypeScript or JavaScript code in a sandbox and returns what it printed and returned. "
				+ "Use it to check any code you wrote before giving it to the user. End the code with `return value;`. "
				+ "Return checks as { case, got, expected } objects (e.g. return [{ case: \"valid\", got: f(1), expected: 2 }]): "
				+ "any check whose got differs from expected fails the run. "
				+ "console.log prints. Available: http.get/post, fetch, JSON, Math, Date, Intl. No files, no require, no Node.")
		public String runCode(@ToolParam(description = "The code to run, ending with return of the result") String code) {
			if (code == null || code.isBlank()) {
				return "Error: nothing ran, the code argument was empty. Call runCode with {\"code\": \"<the whole program, ending with return of the result>\"}.";
			}
			String other = otherLanguage(code);
			if (other != null) {
				return "Cannot run: this sandbox runs only TypeScript/JavaScript, and that is " + other + ". "
						+ "Answer with the " + other + " code now, and say plainly that it was not run here.";
			}
			String wrapped ="tool({ name: \"main\", description: \"main\", run: async () => {\n" + code + "\n} });\n";
			ScriptRuntime.Outcome o = this.scripts.runtime()
				.run("code-runner", wrapped, "main", "{}", this.scripts.sandboxHost("code-runner"), Duration.ofSeconds(20));
			StringBuilder out = new StringBuilder();
			if (!o.logs().isEmpty()) {
				out.append("Printed:\n").append(o.logs().stream().map(l -> l.replaceFirst("^\\w+ ", "")).collect(Collectors.joining("\n"))).append("\n");
			}
			if (o.ok()) {
				out.append("Returned: ").append(o.result().isEmpty() ? "(nothing: end the code with `return value;` to see the result)" : o.result());
				// checks the code made about itself ({ got, expected }) decide whether it passed
				out.append(Checks.report(Checks.of(o.result())));
			}
			else {
				out.append("Error").append(o.line() == null ? "" : " on line " + (o.line() - 1)).append(": ").append(o.error());
			}
			out.append("\n(").append(o.ms()).append(" ms)");
			return out.toString();
		}

	}

	public static class Smith {

		private final ScriptTools scripts;

		Smith(ScriptTools scripts) {
			this.scripts = scripts;
		}

		@Tool(description = "How to write a Forja tool file: the rules, the globals and an example. Read it before writing one.")
		public String toolGuide() {
			return ScriptTools.guide();
		}

		@Tool(description = "Lists the tool files written in TypeScript, with their functions.")
		public String listToolFiles() {
			return this.scripts.list()
				.stream()
				.map(s -> "- " + s.name() + ": " + s.description() + " ["
						+ s.tools().stream().map(ScriptRuntime.Fn::name).collect(Collectors.joining(", ")) + "]"
						+ (s.error() == null ? "" : " BROKEN: " + s.error()))
				.collect(Collectors.joining("\n", "", ""))
				.transform(t -> t.isBlank() ? "No tool files yet." : t);
		}

		@Tool(description = "Reads the code of a tool file.")
		public String readToolFile(@ToolParam(description = "File name, lowercase with dashes") String name) {
			return this.scripts.find(name).map(ScriptTools.Script::code).orElse("No tool file named " + name);
		}

		@Tool(description = "Checks a tool file without saving it: lists the functions it declares, or says why it does not load.")
		public String checkToolFile(@ToolParam(description = "The whole TypeScript file") String code) {
			try {
				var d = this.scripts.check("draft", code);
				return "Loads. Declares: " + d.tools().stream().map(f -> f.name() + "(" + f.params().stream()
					.map(p -> p.name() + (p.required() ? "" : "?") + ": " + p.type()).collect(Collectors.joining(", ")) + ")")
					.collect(Collectors.joining(", "));
			}
			catch (RuntimeException ex) {
				return "Does not load: " + ex.getMessage();
			}
		}

		@Tool(description = "Runs one function of a tool file, not saved yet, with real arguments. Try every tool before saving it.")
		public String tryToolFile(@ToolParam(description = "The whole TypeScript file") String code,
				@ToolParam(description = "Name of the function to call") String function,
				@ToolParam(description = "Arguments as a JSON object, e.g. {\"city\": \"Rio\"}", required = false) String argsJson) {
			ScriptRuntime.Outcome o = this.scripts.trial("draft", code, function, argsJson);
			String logs = o.logs().isEmpty() ? "" : "\nLog:\n" + String.join("\n", o.logs());
			return (o.ok() ? "Returned: " + o.result() : "Failed" + (o.line() == null ? "" : " on line " + o.line()) + ": " + o.error())
					+ logs + "\n(" + o.ms() + " ms)";
		}

		@Tool(description = "Saves a tool file: its functions become available to every agent right away. "
				+ "Only after checkToolFile and tryToolFile worked.")
		public String saveToolFile(@ToolParam(description = "File name: lowercase letters, digits and dashes, e.g. currency") String name,
				@ToolParam(description = "The whole TypeScript file") String code) {
			ScriptTools.Script s = this.scripts.save(name, code);
			return "Saved tools/" + name + ".ts with " + s.tools().stream().map(ScriptRuntime.Fn::name).collect(Collectors.joining(", "))
					+ ". Put \"" + name + "\" in an agent's tools to use it.";
		}

	}

}
