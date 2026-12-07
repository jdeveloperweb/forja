package dev.forja.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/**
 * The open-weight models served by Ollama: what is installed, what each one can do
 * (tools, vision, embedding), what is loaded in memory right now, and a {@link ChatModel}
 * per model name.
 */
public class OllamaModels {

	/**
	 * Ollama's own default. Every call made outside an agent (router, warm-up, vision) uses it:
	 * a different context size makes Ollama reload the whole model, which costs 10 to 100
	 * seconds on a CPU.
	 */
	public static final int DEFAULT_CONTEXT = 4096;

	private final String baseUrl;

	private final String keepAlive;

	private final OllamaApi api;

	private final RestClient rest;

	private final Map<String, ChatModel> chatModels = new ConcurrentHashMap<>();

	private final Map<String, EmbeddingModel> embeddingModels = new ConcurrentHashMap<>();

	private final Map<String, Set<String>> capabilities = new ConcurrentHashMap<>();

	public OllamaModels(String baseUrl, String keepAlive) {
		this.baseUrl = baseUrl;
		this.keepAlive = keepAlive;
		this.api = OllamaApi.builder().baseUrl(baseUrl).build();
		this.rest = RestClient.builder().baseUrl(baseUrl).build();
	}

	public String baseUrl() {
		return this.baseUrl;
	}

	/**
	 * A chat model for the given name. Tool execution is left to the agent loop of Spring
	 * AI Agent, so the model only proposes tool calls.
	 */
	public ChatModel chat(String model, double temperature, int contextWindow) {
		String key = model + "|" + temperature + "|" + contextWindow;
		return this.chatModels.computeIfAbsent(key, k -> OllamaChatModel.builder()
			.ollamaApi(this.api)
			.options(OllamaChatOptions.builder()
				.model(model)
				.temperature(temperature)
				.numCtx(contextWindow)
				.keepAlive(this.keepAlive)
				.build())
			.build());
	}

	public EmbeddingModel embedding(String model) {
		return this.embeddingModels.computeIfAbsent(model, m -> OllamaEmbeddingModel.builder()
			.ollamaApi(this.api)
			.options(OllamaEmbeddingOptions.builder().model(m).keepAlive(this.keepAlive).build())
			.build());
	}

	/** The embedding model, or {@code null} when it is not installed: search then matches words. */
	public EmbeddingModel embeddingIfInstalled(String model) {
		if (model == null || model.isBlank()) {
			return null;
		}
		try {
			boolean installed = list().stream()
				.anyMatch(m -> m.name().equals(model) || m.name().equals(model + ":latest"));
			return installed ? embedding(model) : null;
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** Installed models, biggest last, with their capabilities and whether they are loaded. */
	public List<ModelInfo> list() {
		Map<String, Object> tags = get("/api/tags");
		Set<String> loaded = loadedModels();
		List<ModelInfo> models = new ArrayList<>();
		for (Map<String, Object> m : listOf(tags.get("models"))) {
			String name = (String) m.get("name");
			Map<String, Object> details = mapOf(m.get("details"));
			models.add(new ModelInfo(name, ((Number) m.getOrDefault("size", 0L)).longValue(),
					(String) details.getOrDefault("parameter_size", ""),
					(String) details.getOrDefault("quantization_level", ""),
					(String) details.getOrDefault("family", ""), capabilities(name), loaded.contains(name)));
		}
		models.sort(Comparator.comparingLong(ModelInfo::size));
		return models;
	}

	/** What Ollama says a model can do: completion, tools, vision, embedding, thinking... */
	public Set<String> capabilities(String model) {
		Set<String> known = this.capabilities.get(model);
		if (known != null) {
			return known;
		}
		try {
			Map<String, Object> show = this.rest.post()
				.uri("/api/show")
				.body(Map.of("model", model))
				.retrieve()
				.body(new ParameterizedTypeReference<Map<String, Object>>() {
				});
			Set<String> found = Set.copyOf(stringList(show == null ? null : show.get("capabilities")));
			this.capabilities.put(model, found);
			return found;
		}
		catch (RuntimeException ex) {
			return Set.of();
		}
	}

	public boolean supportsTools(String model) {
		return capabilities(model).contains("tools");
	}

	public Set<String> loadedModels() {
		try {
			return listOf(get("/api/ps").get("models")).stream()
				.map(m -> (String) m.get("name"))
				.collect(Collectors.toSet());
		}
		catch (RuntimeException ex) {
			return Set.of();
		}
	}

	public boolean reachable() {
		try {
			get("/api/version");
			return true;
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

	private Map<String, Object> get(String path) {
		Map<String, Object> body = this.rest.get()
			.uri(path)
			.retrieve()
			.body(new ParameterizedTypeReference<Map<String, Object>>() {
			});
		return body == null ? Map.of() : body;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> listOf(Object value) {
		if (value instanceof List<?> list && (list.isEmpty() || list.get(0) instanceof Map)) {
			return (List<Map<String, Object>>) list;
		}
		return List.of();
	}

	private static List<String> stringList(Object value) {
		if (value instanceof List<?> list) {
			return list.stream().map(String::valueOf).toList();
		}
		return List.of();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> mapOf(Object value) {
		return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
	}

	public record ModelInfo(String name, long size, String parameters, String quantization, String family,
			Set<String> capabilities, boolean loaded) {
	}

}
