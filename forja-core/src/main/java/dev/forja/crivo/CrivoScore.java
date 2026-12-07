package dev.forja.crivo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import dev.forja.run.ForjaEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scores one case from the trace of its run. 100 points: the right tools (40), the right
 * arguments (20), no forbidden tool (15), the right answer (15), finished cleanly (10).
 */
public final class CrivoScore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private CrivoScore() {
	}

	public static Score score(CrivoSpec.Expect expect, List<ForjaEvent> trace, String output, boolean completed) {
		List<String> notes = new ArrayList<>();
		List<ForjaEvent> calls = trace.stream().filter(e -> e.type().equals("tool.started")).toList();
		List<String> called = calls.stream().map(e -> String.valueOf(e.data().get("name"))).toList();

		double tools = 40;
		if (!expect.tools().isEmpty()) {
			long hit = expect.tools().stream().filter(called::contains).count();
			tools = 40.0 * hit / expect.tools().size();
			expect.tools().stream().filter(t -> !called.contains(t)).forEach(t -> notes.add("did not call " + t));
		}

		double args = 20;
		int checks = 0;
		int passed = 0;
		for (Map.Entry<String, Map<String, String>> tool : expect.args().entrySet()) {
			List<JsonNode> argsOfTool = calls.stream()
				.filter(e -> tool.getKey().equals(e.data().get("name")))
				.map(e -> parse(String.valueOf(e.data().get("arguments"))))
				.toList();
			for (Map.Entry<String, String> arg : tool.getValue().entrySet()) {
				checks++;
				Pattern p = Pattern.compile(arg.getValue());
				boolean ok = argsOfTool.stream().anyMatch(a -> {
					JsonNode v = a.path(arg.getKey());
					return !v.isMissingNode() && p.matcher(v.isString() ? v.asString() : v.toString()).find();
				});
				if (ok) {
					passed++;
				}
				else {
					notes.add(tool.getKey() + "." + arg.getKey() + " did not match " + arg.getValue());
				}
			}
		}
		if (checks > 0) {
			args = 20.0 * passed / checks;
		}

		double forbidden = 15;
		for (String t : expect.notTools()) {
			boolean violated = "*".equals(t) ? !called.isEmpty() : called.contains(t);
			if (violated) {
				forbidden = 0;
				notes.add("*".equals(t) ? "called a tool when none was needed: " + called : "called " + t);
			}
		}

		double answer = 15;
		if (!expect.answer().isEmpty()) {
			String text = output == null ? "" : output;
			long hit = expect.answer().stream().filter(r -> Pattern.compile(r).matcher(text).find()).count();
			answer = 15.0 * hit / expect.answer().size();
			if (hit < expect.answer().size()) {
				notes.add("answer did not match " + expect.answer());
			}
		}

		double clean = completed ? 10 : 0;
		if (!completed) {
			notes.add("the run did not complete");
			tools = Math.min(tools, 20);
		}
		double total = Math.round(tools + args + forbidden + answer + clean);
		return new Score(total, total >= 80, notes);
	}

	private static JsonNode parse(String text) {
		try {
			return JSON.readTree(text);
		}
		catch (RuntimeException ex) {
			return JSON.createObjectNode();
		}
	}

	public record Score(double points, boolean passed, List<String> notes) {
	}

}
