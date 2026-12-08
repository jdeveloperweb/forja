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

import dev.forja.model.Providers;
import dev.forja.secret.Secrets;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.ToolCatalog;
import dev.forja.tool.http.HttpTool;
import dev.forja.tool.http.HttpToolSpec;
import dev.forja.tool.http.HttpTools;

/**
 * What agents are built with, beyond the agents themselves: the tools made in the Studio,
 * the hosted model providers and the keys they need.
 */
@RestController
@RequestMapping("/forja/api")
public class KitApi {

	private final HttpTools tools;

	private final ToolCatalog catalog;

	private final Providers providers;

	private final Secrets secrets;

	private final AgentSpecStore agents;

	public KitApi(HttpTools tools, ToolCatalog catalog, Providers providers, Secrets secrets, AgentSpecStore agents) {
		this.tools = tools;
		this.catalog = catalog;
		this.providers = providers;
		this.secrets = secrets;
		this.agents = agents;
	}

	// ---- tools ----

	/** Every toolset, where it comes from, its tools, the agents that use it, and the spec of the ones made here. */
	@GetMapping("/tools")
	public List<Map<String, Object>> tools() {
		var specs = this.tools.store().list();
		var agents = this.agents.list();
		return this.catalog.toolsets().stream().map(t -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("name", t.name());
			m.put("description", t.description());
			m.put("source", t.source());
			m.put("tools", t.tools());
			m.put("usedBy", agents.stream().filter(a -> a.tools().contains(t.name())).map(a -> a.name()).toList());
			specs.stream().filter(s -> s.name().equals(t.name())).findFirst().ifPresent(s -> m.put("spec", s));
			return m;
		}).toList();
	}

	@GetMapping("/tools/{name}")
	public Map<String, Object> tool(@PathVariable String name) {
		HttpToolSpec spec = this.tools.store().find(name)
			.orElseThrow(() -> new IllegalArgumentException("No tool made in the Studio named " + name));
		return Map.of("spec", spec, "yaml", this.tools.store().toYaml(spec));
	}

	@PutMapping("/tools/{name}")
	public Map<String, Object> saveTool(@PathVariable String name, @RequestBody HttpToolSpec spec) {
		if (!name.equals(spec.name())) {
			this.tools.delete(name);
		}
		HttpToolSpec saved = this.tools.save(spec);
		return Map.of("spec", saved, "yaml", this.tools.store().toYaml(saved));
	}

	@PostMapping("/tools/preview")
	public Map<String, Object> previewTool(@RequestBody HttpToolSpec spec) {
		return Map.of("yaml", this.tools.store().toYaml(spec), "toolName", HttpTool.toolName(spec.name() == null ? "" : spec.name()));
	}

	@PostMapping("/tools/parse")
	public HttpToolSpec parseTool(@RequestBody Map<String, String> body) {
		return this.tools.store().parse(body.getOrDefault("yaml", ""));
	}

	/** Calls a tool once, saved or not: body {@code spec} and {@code args}. */
	@PostMapping("/tools/try")
	public HttpTool.Trial tryTool(@RequestBody TryBody body) {
		return this.tools.trial(body.spec(), body.args() == null ? Map.of() : body.args());
	}

	@DeleteMapping("/tools/{name}")
	public void deleteTool(@PathVariable String name) {
		this.tools.delete(name);
	}

	public record TryBody(HttpToolSpec spec, Map<String, Object> args) {
	}

	// ---- providers ----

	@GetMapping("/providers")
	public List<Map<String, Object>> providers() {
		return this.providers.list().stream().map(this.providers::describe).toList();
	}

	/** Body: the provider, and {@code apiKey} when it changes (it is never sent back). */
	@PutMapping("/providers/{name}")
	public Map<String, Object> saveProvider(@PathVariable String name, @RequestBody ProviderBody body) {
		if (!name.equals(body.name())) {
			this.providers.delete(name);
		}
		Providers.Provider saved = this.providers.save(new Providers.Provider(body.name(), body.kind(), body.baseUrl(),
				body.keyRef(), body.models(), body.priceIn(), body.priceOut()), body.apiKey());
		return this.providers.describe(saved);
	}

	/** Checks the key by listing the models it can use: free on every provider. */
	@PostMapping("/providers/{name}/discover")
	public Map<String, Object> discover(@PathVariable String name) {
		return Map.of("models", this.providers.discover(name));
	}

	@DeleteMapping("/providers/{name}")
	public void deleteProvider(@PathVariable String name) {
		this.providers.delete(name);
	}

	public record ProviderBody(String name, String kind, String baseUrl, String keyRef, List<String> models,
			Double priceIn, Double priceOut, String apiKey) {
	}

	// ---- secrets ----

	@GetMapping("/secrets")
	public List<Map<String, Object>> secrets() {
		return this.secrets.list();
	}

	@PutMapping("/secrets/{name}")
	public void putSecret(@PathVariable String name, @RequestBody Map<String, String> body) {
		this.secrets.put(name, body.get("value"));
	}

	@DeleteMapping("/secrets/{name}")
	public void deleteSecret(@PathVariable String name) {
		this.secrets.delete(name);
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

	@ExceptionHandler(RuntimeException.class)
	public ResponseEntity<Map<String, String>> failure(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

}
