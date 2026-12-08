package dev.forja.tool.http;

import java.util.List;
import java.util.Map;

import dev.forja.secret.Secrets;
import dev.forja.tool.ToolCatalog;

/** Keeps the tools made in the Studio registered in the {@link ToolCatalog}, as they are saved and deleted. */
public class HttpTools {

	private final HttpToolStore store;

	private final ToolCatalog catalog;

	private final Secrets secrets;

	public HttpTools(HttpToolStore store, ToolCatalog catalog, Secrets secrets) {
		this.store = store;
		this.catalog = catalog;
		this.secrets = secrets;
		store.list().forEach(this::register);
	}

	public HttpToolStore store() {
		return this.store;
	}

	public HttpToolSpec save(HttpToolSpec spec) {
		if (this.catalog.has(spec.name()) && this.store.find(spec.name()).isEmpty()) {
			throw new IllegalArgumentException("There is already a toolset named '" + spec.name() + "' in the code");
		}
		HttpToolSpec saved = this.store.save(spec);
		register(saved);
		return saved;
	}

	public void delete(String name) {
		if (this.store.find(name).isPresent()) {
			this.store.delete(name);
			this.catalog.remove(name);
		}
	}

	/** Calls the tool once, saved or not, and says everything that happened. */
	public HttpTool.Trial trial(HttpToolSpec spec, Map<String, Object> args) {
		this.store.validate(spec);
		return new HttpTool(spec, this.secrets).trial(args);
	}

	private void register(HttpToolSpec spec) {
		this.catalog.register(spec.name(), spec.description(), List.of(new HttpTool(spec, this.secrets)), "http");
	}

}
