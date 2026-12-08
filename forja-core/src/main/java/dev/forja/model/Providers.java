package dev.forja.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import dev.forja.secret.Secrets;

/**
 * Hosted models paid per token, next to the local ones: OpenAI, Anthropic, and every service
 * that speaks the OpenAI API (Groq, OpenRouter, DeepSeek, Mistral, Together, Gemini, a vLLM
 * or LM Studio of your own...). An agent names one as {@code provider/model}, for example
 * {@code openai/gpt-5-mini} or {@code anthropic/claude-sonnet-5-5}. The API key is a secret,
 * never written to the agent's YAML.
 */
public class Providers {

	public static final Set<String> KINDS = Set.of("openai", "anthropic");

	private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,30}");

	private final JdbcClient jdbc;

	private final Secrets secrets;

	private final Map<String, ChatModel> chatModels = new ConcurrentHashMap<>();

	public Providers(JdbcClient jdbc, Secrets secrets) {
		this.jdbc = jdbc;
		this.secrets = secrets;
	}

	/**
	 * A provider. {@code keyRef} names the secret that holds the API key; {@code models} are
	 * the ones offered to agents; prices are US dollars per million tokens, to show what each
	 * run cost.
	 */
	public record Provider(String name, String kind, String baseUrl, String keyRef, List<String> models,
			Double priceIn, Double priceOut) {

		public String effectiveBaseUrl() {
			if (this.baseUrl != null && !this.baseUrl.isBlank()) {
				return this.baseUrl.replaceAll("/+$", "");
			}
			return "anthropic".equals(this.kind) ? "https://api.anthropic.com" : "https://api.openai.com/v1";
		}

	}

	public List<Provider> list() {
		return this.jdbc.sql("SELECT * FROM forja_providers ORDER BY name").query((rs, i) -> new Provider(
				rs.getString("name"), rs.getString("kind"), rs.getString("base_url"), rs.getString("key_ref"),
				split(rs.getString("models")), rs.getObject("price_in") == null ? null : rs.getDouble("price_in"),
				rs.getObject("price_out") == null ? null : rs.getDouble("price_out")))
			.list();
	}

	public Optional<Provider> find(String name) {
		return list().stream().filter(p -> p.name().equals(name)).findFirst();
	}

	/** Saves a provider; a non-blank {@code apiKey} is stored as its secret. */
	public Provider save(Provider p, String apiKey) {
		if (p.name() == null || !NAME.matcher(p.name()).matches()) {
			throw new IllegalArgumentException("A provider name is made of lowercase letters, digits and dashes");
		}
		if (!KINDS.contains(p.kind())) {
			throw new IllegalArgumentException("The kind of a provider is openai (or any OpenAI-compatible API) or anthropic");
		}
		String keyRef = p.keyRef() == null || p.keyRef().isBlank()
				? p.name().toUpperCase(Locale.ROOT).replace('-', '_') + "_API_KEY" : p.keyRef().strip();
		if (apiKey != null && !apiKey.isBlank()) {
			this.secrets.put(keyRef, apiKey);
		}
		Provider saved = new Provider(p.name(), p.kind(), p.baseUrl() == null ? null : p.baseUrl().strip(), keyRef,
				p.models() == null ? List.of() : p.models().stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList(),
				p.priceIn(), p.priceOut());
		this.jdbc.sql("INSERT INTO forja_providers(name, kind, base_url, key_ref, models, price_in, price_out, updated_at) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(name) DO UPDATE SET kind = excluded.kind, "
				+ "base_url = excluded.base_url, key_ref = excluded.key_ref, models = excluded.models, "
				+ "price_in = excluded.price_in, price_out = excluded.price_out, updated_at = excluded.updated_at")
			.params(saved.name(), saved.kind(), saved.baseUrl(), saved.keyRef(), String.join(",", saved.models()),
					saved.priceIn(), saved.priceOut(), System.currentTimeMillis())
			.update();
		this.chatModels.keySet().removeIf(k -> k.startsWith(saved.name() + "/"));
		return saved;
	}

	public void delete(String name) {
		this.jdbc.sql("DELETE FROM forja_providers WHERE name = ?").param(name).update();
		this.chatModels.keySet().removeIf(k -> k.startsWith(name + "/"));
	}

	public boolean hasKey(Provider p) {
		return this.secrets.get(p.keyRef()) != null;
	}

	public String maskedKey(Provider p) {
		return Secrets.mask(this.secrets.get(p.keyRef()));
	}

	/** True when the model name starts with a provider's name: {@code openai/gpt-5-mini}. */
	public boolean owns(String model) {
		return providerOf(model).isPresent();
	}

	public Optional<Provider> providerOf(String model) {
		if (model == null) {
			return Optional.empty();
		}
		int slash = model.indexOf('/');
		return slash <= 0 ? Optional.empty() : find(model.substring(0, slash));
	}

	/** What a call cost, in US dollars, when the provider has prices; else null. */
	public Double cost(String model, int promptTokens, int completionTokens) {
		return providerOf(model).filter(p -> p.priceIn() != null || p.priceOut() != null)
			.map(p -> (promptTokens * (p.priceIn() == null ? 0 : p.priceIn())
					+ completionTokens * (p.priceOut() == null ? 0 : p.priceOut())) / 1_000_000.0)
			.orElse(null);
	}

	public ChatModel chat(String model, double temperature) {
		Provider p = providerOf(model).orElseThrow(() -> new IllegalArgumentException("No provider for " + model));
		String id = model.substring(p.name().length() + 1);
		String key = this.secrets.get(p.keyRef());
		if (key == null) {
			throw new IllegalStateException("No API key for " + p.name() + ": set " + p.keyRef()
					+ " in Studio > Models > Providers, or as an environment variable");
		}
		return this.chatModels.computeIfAbsent(model + "|" + temperature + "|" + key.hashCode(),
				k -> "anthropic".equals(p.kind()) ? anthropic(p, id, key, temperature) : openai(p, id, key, temperature));
	}

	private static ChatModel openai(Provider p, String model, String key, double temperature) {
		OpenAiChatOptions.Builder options = OpenAiChatOptions.builder();
		options.apiKey(key);
		options.baseUrl(p.effectiveBaseUrl());
		options.model(model);
		// OpenAI's reasoning models only take their default temperature
		if (!(p.effectiveBaseUrl().contains("api.openai.com") && model.matches("(o\\d|gpt-5).*"))) {
			options.temperature(temperature);
		}
		return OpenAiChatModel.builder().options(options.build()).build();
	}

	private static ChatModel anthropic(Provider p, String model, String key, double temperature) {
		AnthropicChatOptions.Builder options = AnthropicChatOptions.builder();
		options.apiKey(key);
		options.baseUrl(p.effectiveBaseUrl());
		options.model(model);
		options.temperature(temperature);
		options.maxTokens(4096);
		return AnthropicChatModel.builder().options(options.build()).build();
	}

	/**
	 * Asks the provider which models the key can use. Listing models is free on every
	 * provider: it checks the key without spending a token.
	 */
	public List<String> discover(String name) {
		Provider p = find(name).orElseThrow(() -> new IllegalArgumentException("No provider named " + name));
		String key = this.secrets.get(p.keyRef());
		if (key == null) {
			throw new IllegalStateException("No API key for " + p.name() + " (" + p.keyRef() + ")");
		}
		RestClient.RequestHeadersSpec<?> call;
		if ("anthropic".equals(p.kind())) {
			call = RestClient.create()
				.get()
				.uri(p.effectiveBaseUrl() + "/v1/models?limit=100")
				.header("x-api-key", key)
				.header("anthropic-version", "2023-06-01");
		}
		else {
			call = RestClient.create().get().uri(p.effectiveBaseUrl() + "/models").header("Authorization", "Bearer " + key);
		}
		Map<String, Object> body = call.retrieve().body(new ParameterizedTypeReference<Map<String, Object>>() {
		});
		List<String> ids = new ArrayList<>();
		if (body != null && body.get("data") instanceof List<?> data) {
			for (Object item : data) {
				if (item instanceof Map<?, ?> m && m.get("id") != null) {
					ids.add(String.valueOf(m.get("id")));
				}
			}
		}
		ids.sort(null);
		return ids;
	}

	/** The models of every provider, as the Studio lists models. */
	public List<OllamaModels.ModelInfo> models() {
		List<OllamaModels.ModelInfo> out = new ArrayList<>();
		for (Provider p : list()) {
			for (String m : p.models()) {
				out.add(new OllamaModels.ModelInfo(p.name() + "/" + m, 0, "", "", p.kind(),
						Set.of("completion", "tools", "vision"), true, p.name()));
			}
		}
		return out;
	}

	public Map<String, Object> describe(Provider p) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", p.name());
		m.put("kind", p.kind());
		m.put("baseUrl", p.baseUrl() == null ? "" : p.baseUrl());
		m.put("effectiveBaseUrl", p.effectiveBaseUrl());
		m.put("keyRef", p.keyRef());
		m.put("hasKey", hasKey(p));
		m.put("maskedKey", maskedKey(p));
		m.put("models", p.models());
		m.put("priceIn", p.priceIn());
		m.put("priceOut", p.priceOut());
		return m;
	}

	private static List<String> split(String csv) {
		return csv == null || csv.isBlank() ? List.of()
				: Arrays.stream(csv.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
	}

}
