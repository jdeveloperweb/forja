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
 * Every model an agent can use: the open-weight ones Ollama serves (what is installed,
 * what each can do, what is loaded in memory right now) and the hosted ones of the
 * {@link Providers}, named {@code provider/model}. One {@link ChatModel} per name.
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

	private Providers providers;

	public String baseUrl() {
		return this.baseUrl;
	}

	public void setProviders(Providers providers) {
		this.providers = providers;
	}

	/** A hosted model, paid per token, rather than one of the local Ollama. */
	public boolean isRemote(String model) {
		return this.providers != null && this.providers.owns(model);
	}

	/** What a call to a hosted model cost, in US dollars, when its provider has prices. */
	public Double cost(String model, int promptTokens, int completionTokens) {
		return this.providers == null ? null : this.providers.cost(model, promptTokens, completionTokens);
	}

	/**
	 * A chat model for the given name. Tool execution is left to the agent loop of Spring
	 * AI Agent, so the model only proposes tool calls.
	 */
	public ChatModel chat(String model, double temperature, int contextWindow) {
		// the model's profile wins on the window and keep-alive: one size per model, no reloads
		ModelProfiles.Profile profile = this.profiles == null ? null : this.profiles.find(model).orElse(null);
		if (profile != null && profile.temperature() != null && temperature == DEFAULT_TEMPERATURE) {
			temperature = profile.temperature();
		}
		if (isRemote(model)) {
			return this.providers.chat(model, temperature);
		}
		int ctx = profile != null && profile.contextWindow() != null ? profile.contextWindow() : contextWindow;
		String keep = profile != null && profile.keepAlive() != null ? profile.keepAlive() : this.keepAlive;
		double temp = temperature;
		String key = model + "|" + temp + "|" + ctx + "|" + keep;
		return this.chatModels.computeIfAbsent(key, k -> OllamaChatModel.builder()
			.ollamaApi(this.api)
			.options(OllamaChatOptions.builder()
				.model(model)
				.temperature(temp)
				.numCtx(ctx)
				.keepAlive(keep)
				.build())
			.build());
	}

	/** The temperature agents get when they do not set one: a model profile may replace it. */
	public static final double DEFAULT_TEMPERATURE = 0.2;

	private ModelProfiles profiles;

	public void setProfiles(ModelProfiles profiles) {
		this.profiles = profiles;
	}

	public ModelProfiles profiles() {
		return this.profiles;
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
			boolean installed = local().stream()
				.anyMatch(m -> m.name().equals(model) || m.name().equals(model + ":latest"));
			return installed ? embedding(model) : null;
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** Hosted models first, then the installed ones, biggest last. */
	public List<ModelInfo> list() {
		List<ModelInfo> all = new ArrayList<>(this.providers == null ? List.of() : this.providers.models());
		try {
			all.addAll(local());
		}
		catch (RuntimeException ex) {
			// Ollama is down: the hosted models still work
		}
		return all;
	}

	/** Installed models, biggest last, with their capabilities and whether they are loaded. */
	public List<ModelInfo> local() {
		Map<String, Object> tags = get("/api/tags");
		Set<String> loaded = loadedModels();
		List<ModelInfo> models = new ArrayList<>();
		for (Map<String, Object> m : listOf(tags.get("models"))) {
			String name = (String) m.get("name");
			Map<String, Object> details = mapOf(m.get("details"));
			models.add(new ModelInfo(name, ((Number) m.getOrDefault("size", 0L)).longValue(),
					(String) details.getOrDefault("parameter_size", ""),
					(String) details.getOrDefault("quantization_level", ""),
					(String) details.getOrDefault("family", ""), capabilities(name), loaded.contains(name), null));
		}
		models.sort(Comparator.comparingLong(ModelInfo::size));
		return models;
	}

	/** What Ollama says a model can do: completion, tools, vision, embedding, thinking... */
	public Set<String> capabilities(String model) {
		if (isRemote(model)) {
			return Set.of("completion", "tools", "vision");
		}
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

	/** A model; {@code provider} is null for the local ones Ollama serves. */
	public record ModelInfo(String name, long size, String parameters, String quantization, String family,
			Set<String> capabilities, boolean loaded, String provider) {
	}

}
