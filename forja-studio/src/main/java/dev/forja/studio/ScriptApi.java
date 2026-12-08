package dev.forja.studio;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.script.ScriptRuntime;
import dev.forja.tool.script.ScriptTools;
import tools.jackson.databind.json.JsonMapper;

/** Tools written in TypeScript: write, check, try, save, and ask a model to draft one. */
@RestController
@RequestMapping("/forja/api")
public class ScriptApi {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ScriptTools scripts;

	private final AgentSpecStore agents;

	public ScriptApi(ScriptTools scripts, AgentSpecStore agents) {
		this.scripts = scripts;
		this.agents = agents;
	}

	@GetMapping("/scripts")
	public List<Map<String, Object>> list() {
		var all = this.agents.list();
		return this.scripts.list().stream().map(s -> {
			Map<String, Object> m = view(s);
			m.remove("code");
			m.put("usedBy", all.stream().filter(a -> a.tools().contains(s.name())).map(a -> a.name()).toList());
			return m;
		}).toList();
	}

	@GetMapping("/scripts/types")
	public Map<String, String> types() {
		return Map.of("types", ScriptTools.types(), "guide", ScriptTools.guide());
	}

	@GetMapping("/scripts/{name}")
	public Map<String, Object> get(@PathVariable String name) {
		return view(this.scripts.find(name).orElseThrow(() -> new IllegalArgumentException("No tool file named " + name)));
	}

	@PutMapping("/scripts/{name}")
	public Map<String, Object> save(@PathVariable String name, @RequestBody Map<String, String> body) {
		return view(this.scripts.save(name, body.get("code")));
	}

	@DeleteMapping("/scripts/{name}")
	public Map<String, Object> delete(@PathVariable String name) {
		this.scripts.delete(name);
		return Map.of("deleted", name);
	}

	/** What the code declares, or why it does not load: the editor calls it as you type. */
	@PostMapping("/scripts/check")
	public Map<String, Object> check(@RequestBody Map<String, String> body) {
		ScriptRuntime.Declared d = this.scripts.check(body.get("name"), body.get("code"));
		return Map.of("description", d.description(), "tools", d.tools());
	}

	@PostMapping("/scripts/try")
	public ScriptRuntime.Outcome tryIt(@RequestBody Map<String, Object> body) {
		return this.scripts.trial((String) body.get("name"), (String) body.get("code"), (String) body.get("function"),
				JSON.writeValueAsString(body.getOrDefault("args", Map.of())));
	}

	/** A model writes the file (or fixes it): nothing is saved, the code goes to the editor. */
	@PostMapping("/scripts/draft")
	public Map<String, Object> draft(@RequestBody Map<String, String> body) {
		String description = body.get("description");
		if (description == null || description.isBlank()) {
			throw new IllegalArgumentException("Say what the tool should do");
		}
		long t = System.currentTimeMillis();
		String code = this.scripts.draft(description, body.get("model"), body.get("code"), body.get("error"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("code", code);
		out.put("ms", System.currentTimeMillis() - t);
		try {
			out.put("tools", this.scripts.check(body.get("name"), code).tools());
		}
		catch (RuntimeException ex) {
			out.put("error", ex.getMessage());
		}
		return out;
	}

	/** Any tool of this Forja, called over HTTP: from n8n, a script, another system. */
	@PostMapping("/tools/call/{function}")
	public Map<String, Object> call(@PathVariable String function, @RequestBody(required = false) Map<String, Object> args) {
		long t = System.currentTimeMillis();
		String result = this.scripts.callAny(function, JSON.writeValueAsString(args == null ? Map.of() : args));
		if (result.startsWith("\"") && result.endsWith("\"")) { // a tool written in Java returning text
			result = JSON.readValue(result, String.class);
		}
		return Map.of("result", result, "ms", System.currentTimeMillis() - t);
	}

	private static Map<String, Object> view(ScriptTools.Script s) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", s.name());
		m.put("code", s.code());
		m.put("description", s.description());
		m.put("tools", s.tools());
		m.put("error", s.error());
		return m;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException ex) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", String.valueOf(ex.getMessage()));
		if (ex instanceof ScriptRuntime.ScriptException se && se.line() != null) {
			body.put("line", se.line());
		}
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
	}

	@ExceptionHandler(IllegalStateException.class)
	public ResponseEntity<Map<String, Object>> failed(IllegalStateException ex) {
		return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

}
