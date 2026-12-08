package dev.forja.tool.script;

import java.util.function.Function;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** One function of a TypeScript tool file, as the model sees it. */
public class ScriptTool implements ToolCallback {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ScriptRuntime.Fn fn;

	private final ToolDefinition definition;

	private final Function<String, ScriptRuntime.Outcome> call;

	public ScriptTool(ScriptRuntime.Fn fn, Function<String, ScriptRuntime.Outcome> call) {
		this.fn = fn;
		this.call = call;
		this.definition = ToolDefinition.builder()
			.name(fn.name())
			.description(fn.description().isBlank() ? fn.name() : fn.description())
			.inputSchema(schema(fn))
			.build();
	}

	public ScriptRuntime.Fn fn() {
		return this.fn;
	}

	@Override
	public ToolDefinition getToolDefinition() {
		return this.definition;
	}

	@Override
	public String call(String toolInput) {
		ScriptRuntime.Outcome o = this.call.apply(toolInput);
		return o.ok() ? o.result() : "The tool " + this.fn.name() + " failed: " + o.error();
	}

	static String schema(ScriptRuntime.Fn fn) {
		ObjectNode schema = JSON.createObjectNode();
		schema.put("type", "object");
		ObjectNode props = schema.putObject("properties");
		ArrayNode required = schema.putArray("required");
		for (ScriptRuntime.Param p : fn.params()) {
			ObjectNode prop = props.putObject(p.name());
			prop.put("type", p.type());
			if (p.description() != null && !p.description().isBlank()) {
				prop.put("description", p.description());
			}
			if (p.enumValues() != null && !p.enumValues().isEmpty()) {
				ArrayNode e = prop.putArray("enum");
				p.enumValues().forEach(e::add);
			}
			if ("array".equals(p.type())) {
				Object t = p.items() == null ? null : p.items().get("type");
				prop.putObject("items").put("type", t == null ? "string" : String.valueOf(t));
			}
			if (p.required()) {
				required.add(p.name());
			}
		}
		return schema.toString();
	}

}
