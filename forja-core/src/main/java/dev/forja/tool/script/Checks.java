package dev.forja.tool.script;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the checks a piece of code returns about itself: every object with a {@code got} and an
 * {@code expected}, anywhere in what it returned. That turns "it ran" into "it gave the right
 * answers": a check that does not match fails the run, so an agent that must use runCode cannot
 * hand over code that runs but is wrong.
 *
 * <pre>
 * return [
 *   { case: "valid CPF",   got: isCpf("111.444.777-35"), expected: true },
 *   { case: "all the same", got: isCpf("111.111.111-11"), expected: false },
 * ];
 * </pre>
 */
public final class Checks {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private Checks() {
	}

	/** One check: its label, and whether what came out is what was expected. */
	public record Check(String label, JsonNode got, JsonNode expected, boolean ok) {
	}

	/** The checks in a returned JSON value; empty when it has none or is not JSON. */
	public static List<Check> of(String returned) {
		List<Check> out = new ArrayList<>();
		if (returned == null || returned.isBlank()) {
			return out;
		}
		JsonNode root;
		try {
			root = JSON.readTree(returned);
		}
		catch (RuntimeException ex) {
			return out;
		}
		collect(root, "", out);
		return out;
	}

	/** The text runCode adds after "Returned:": a line per wrong check, then the count. */
	public static String report(List<Check> checks) {
		if (checks.isEmpty()) {
			return "";
		}
		long wrong = checks.stream().filter(c -> !c.ok()).count();
		StringBuilder out = new StringBuilder();
		for (Check c : checks) {
			if (!c.ok()) {
				out.append("\nWrong: ").append(c.label()).append(": got ").append(c.got()).append(", expected ").append(c.expected());
			}
		}
		out.append(wrong == 0 ? "\nChecks: all " + checks.size() + " right."
				: "\nFailed: " + wrong + " of " + checks.size() + " checks wrong. Fix the code and run it again.");
		return out.toString();
	}

	private static void collect(JsonNode node, String path, List<Check> out) {
		if (node == null) {
			return;
		}
		if (node.isObject() && node.has("got") && node.has("expected")) {
			JsonNode got = node.get("got");
			JsonNode expected = node.get("expected");
			out.add(new Check(label(node, path, out.size()), got, expected, same(got, expected)));
			return;
		}
		if (node.isObject()) {
			for (var e : node.properties()) {
				collect(e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(), out);
			}
		}
		else if (node.isArray()) {
			for (int i = 0; i < node.size(); i++) {
				collect(node.get(i), path + "[" + i + "]", out);
			}
		}
	}

	private static String label(JsonNode check, String path, int index) {
		for (String key : List.of("case", "name", "label", "test", "input")) {
			JsonNode v = check.get(key);
			if (v != null && !v.isNull()) {
				return v.isString() ? v.asString() : v.toString();
			}
		}
		return path.isEmpty() ? "check " + (index + 1) : path;
	}

	/** Equal as values: 1 and 1.0 are the same, and so are objects with keys in another order. */
	static boolean same(JsonNode a, JsonNode b) {
		if (a == null || b == null) {
			return a == b;
		}
		if (a.isNumber() && b.isNumber()) {
			return Math.abs(a.asDouble() - b.asDouble()) <= 1e-9 * Math.max(1, Math.abs(b.asDouble()));
		}
		if (a.isObject() && b.isObject()) {
			if (a.size() != b.size()) {
				return false;
			}
			for (var e : b.properties()) {
				if (!same(a.get(e.getKey()), e.getValue())) {
					return false;
				}
			}
			return true;
		}
		if (a.isArray() && b.isArray()) {
			if (a.size() != b.size()) {
				return false;
			}
			for (int i = 0; i < a.size(); i++) {
				if (!same(a.get(i), b.get(i))) {
					return false;
				}
			}
			return true;
		}
		return a.equals(b);
	}

}
