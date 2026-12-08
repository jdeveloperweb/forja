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
 *
 * <p>Then the gates: toolsPass, language, maxSeconds and judge. A case that misses one of them
 * does not pass, whatever its points, and its points stop at {@value #GATE_CAP}.
 */
public final class CrivoScore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The most a case gets when it misses a gate. */
	public static final int GATE_CAP = 60;

	private CrivoScore() {
	}

	/** What the judge model said about an answer. */
	public record Verdict(boolean pass, String reason) {
	}

	public static Score score(CrivoSpec.Expect expect, List<ForjaEvent> trace, String output, boolean completed) {
		return score(expect, trace, output, completed, -1, null, 80);
	}

	public static Score score(CrivoSpec.Expect expect, List<ForjaEvent> trace, String output, boolean completed,
			long durationMs, Verdict verdict, int minScore) {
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

		boolean gates = true;
		if (Boolean.TRUE.equals(expect.toolsPass())) {
			// the last result of each tool counts: a fixed second try is fine
			Map<String, Boolean> last = new java.util.LinkedHashMap<>();
			for (ForjaEvent e : trace) {
				if (e.type().equals("tool.completed")) {
					Object ok = e.data().get("ok");
					last.put(String.valueOf(e.data().get("name")), !Boolean.FALSE.equals(ok));
				}
				else if (e.type().equals("tool.failed")) {
					last.put(String.valueOf(e.data().get("name")), false);
				}
			}
			List<String> wanted = expect.tools().isEmpty() ? List.copyOf(last.keySet()) : expect.tools();
			for (String t : wanted) {
				Boolean ok = last.get(t);
				if (ok == null) {
					if (expect.tools().isEmpty()) {
						continue;
					}
					gates = false;
					notes.add(t + " never finished");
				}
				else if (!ok) {
					gates = false;
					notes.add("the last " + t + " call failed");
				}
			}
		}
		if (expect.language() != null && !expect.language().isBlank()) {
			String said = dev.forja.spec.Languages.detect(output);
			if (!sameLanguage(expect.language(), said)) {
				gates = false;
				notes.add("answered in " + (said == null ? "an unknown language" : said) + ", not " + expect.language());
			}
		}
		if (expect.maxSeconds() != null && durationMs >= 0 && durationMs > expect.maxSeconds() * 1000L) {
			gates = false;
			notes.add("took " + Math.round(durationMs / 1000.0) + " s, more than " + expect.maxSeconds() + " s");
		}
		if (expect.judge() != null && !expect.judge().isBlank()) {
			if (verdict == null) {
				gates = false;
				notes.add("the judge did not answer");
			}
			else if (!verdict.pass()) {
				gates = false;
				notes.add("judge: " + verdict.reason());
			}
		}
		if (!gates) {
			total = Math.min(total, GATE_CAP);
		}
		return new Score(total, gates && total >= minScore, notes);
	}

	/** "pt-BR", "pt", "português" and "Brazilian Portuguese" are the same language here. */
	static boolean sameLanguage(String wanted, String detected) {
		if (detected == null) {
			return false;
		}
		return family(wanted).equals(family(detected));
	}

	private static String family(String language) {
		String l = java.text.Normalizer.normalize(language.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "");
		if (l.startsWith("pt") || l.contains("portug")) {
			return "pt";
		}
		if (l.startsWith("es") || l.contains("spanish") || l.contains("espan")) {
			return "es";
		}
		if (l.startsWith("en") || l.contains("english") || l.contains("ingles")) {
			return "en";
		}
		if (l.startsWith("fr") || l.contains("french") || l.contains("frances")) {
			return "fr";
		}
		return l;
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
