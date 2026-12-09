package dev.forja.run;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers that must be JSON ({@code options.output}): finds the JSON in what the model wrote and
 * checks it against the schema. Covers the part of JSON Schema that answers need: {@code type},
 * {@code required}, {@code properties}, {@code items}, {@code enum}, {@code minimum},
 * {@code maximum}, {@code minLength}, {@code maxLength}, {@code minItems} and
 * {@code additionalProperties: false}.
 */
public final class JsonAnswer {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Pattern FENCE = Pattern.compile("```(?:json)?\\s*\\n(.*?)```", Pattern.DOTALL);

	private JsonAnswer() {
	}

	/** The JSON in an answer: a fenced block, the whole answer, or its first object or array. Null when none parses. */
	public static JsonNode find(String answer) {
		if (answer == null || answer.isBlank()) {
			return null;
		}
		Matcher m = FENCE.matcher(answer);
		while (m.find()) {
			JsonNode node = parse(m.group(1));
			if (node != null) {
				return node;
			}
		}
		JsonNode whole = parse(answer.strip());
		if (whole != null) {
			return whole;
		}
		for (char open : new char[] { '{', '[' }) {
			int start = answer.indexOf(open);
			int end = answer.lastIndexOf(open == '{' ? '}' : ']');
			if (start >= 0 && end > start) {
				JsonNode node = parse(answer.substring(start, end + 1));
				if (node != null) {
					return node;
				}
			}
		}
		return null;
	}

	private static JsonNode parse(String text) {
		try {
			JsonNode node = JSON.readTree(text);
			return node != null && (node.isObject() || node.isArray()) ? node : null;
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** The answer as compact JSON, as clients get it. */
	public static String write(JsonNode node) {
		return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node);
	}

	/** The schema as JSON text, to show the model what to write. */
	public static String schemaText(Map<String, Object> schema) {
		return JSON.writeValueAsString(schema);
	}

	/** What does not match the schema, one line each; empty when it matches. */
	public static List<String> check(JsonNode value, Map<String, Object> schema) {
		List<String> problems = new ArrayList<>();
		check(value, JSON.valueToTree(schema), "$", problems);
		return problems;
	}

	private static void check(JsonNode value, JsonNode schema, String path, List<String> out) {
		if (schema == null || !schema.isObject() || out.size() > 12) {
			return;
		}
		JsonNode type = schema.get("type");
		if (type != null && !typeMatches(value, type)) {
			out.add(path + " should be " + (type.isArray() ? type.toString() : type.asString()) + ", got " + kind(value));
			return;
		}
		JsonNode allowed = schema.get("enum");
		if (allowed != null && allowed.isArray()) {
			boolean found = false;
			for (JsonNode a : allowed) {
				found |= a.equals(value);
			}
			if (!found) {
				out.add(path + " should be one of " + allowed + ", got " + value);
			}
		}
		if (value.isNumber()) {
			if (schema.has("minimum") && value.asDouble() < schema.get("minimum").asDouble()) {
				out.add(path + " should be at least " + schema.get("minimum"));
			}
			if (schema.has("maximum") && value.asDouble() > schema.get("maximum").asDouble()) {
				out.add(path + " should be at most " + schema.get("maximum"));
			}
		}
		if (value.isString()) {
			int n = value.asString().length();
			if (schema.has("minLength") && n < schema.get("minLength").asInt()) {
				out.add(path + " should have at least " + schema.get("minLength") + " characters");
			}
			if (schema.has("maxLength") && n > schema.get("maxLength").asInt()) {
				out.add(path + " should have at most " + schema.get("maxLength") + " characters");
			}
		}
		if (value.isObject()) {
			JsonNode required = schema.get("required");
			if (required != null && required.isArray()) {
				for (JsonNode r : required) {
					if (!value.has(r.asString()) || value.get(r.asString()).isNull()) {
						out.add(path + "." + r.asString() + " is missing");
					}
				}
			}
			JsonNode props = schema.get("properties");
			if (props != null && props.isObject()) {
				for (Map.Entry<String, JsonNode> p : props.properties()) {
					JsonNode v = value.get(p.getKey());
					if (v != null && !v.isNull()) {
						check(v, p.getValue(), path + "." + p.getKey(), out);
					}
				}
				JsonNode extra = schema.get("additionalProperties");
				if (extra != null && extra.isBoolean() && !extra.asBoolean()) {
					for (Iterator<String> it = value.propertyNames().iterator(); it.hasNext();) {
						String name = it.next();
						if (!props.has(name)) {
							out.add(path + "." + name + " is not allowed");
						}
					}
				}
			}
		}
		if (value.isArray()) {
			if (schema.has("minItems") && value.size() < schema.get("minItems").asInt()) {
				out.add(path + " should have at least " + schema.get("minItems") + " items");
			}
			JsonNode items = schema.get("items");
			for (int i = 0; i < value.size() && items != null; i++) {
				check(value.get(i), items, path + "[" + i + "]", out);
			}
		}
	}

	private static boolean typeMatches(JsonNode value, JsonNode type) {
		if (type.isArray()) {
			for (JsonNode t : type) {
				if (typeMatches(value, t)) {
					return true;
				}
			}
			return false;
		}
		return switch (type.asString()) {
			case "object" -> value.isObject();
			case "array" -> value.isArray();
			case "string" -> value.isString();
			case "integer" -> value.isIntegralNumber() || (value.isNumber() && value.asDouble() == Math.rint(value.asDouble()));
			case "number" -> value.isNumber();
			case "boolean" -> value.isBoolean();
			case "null" -> value.isNull();
			default -> true;
		};
	}

	private static String kind(JsonNode v) {
		if (v.isObject()) {
			return "an object";
		}
		if (v.isArray()) {
			return "an array";
		}
		if (v.isString()) {
			return "the text " + v;
		}
		if (v.isNull()) {
			return "null";
		}
		return v.toString();
	}

}
