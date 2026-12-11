package dev.forja.trigger;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The few calls of the Telegram Bot API a bot needs, on the JDK's HTTP client. The base URL is
 * configurable ({@code forja.telegram.api-url}) so tests talk to a server of their own.
 * Error messages never carry the token.
 */
public class TelegramClient {

	public static final String DEFAULT_API_URL = "https://api.telegram.org";

	/** Telegram refuses longer messages. */
	public static final int MAX_MESSAGE = 4096;

	private static final Pattern TOKEN = Pattern.compile("\\d{3,15}:[A-Za-z0-9_-]{20,80}");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final String baseUrl;

	private final String token;

	private final HttpClient http;

	public TelegramClient(String baseUrl, String token, HttpClient http) {
		this.baseUrl = (baseUrl == null || baseUrl.isBlank() ? DEFAULT_API_URL : baseUrl).replaceAll("/+$", "");
		this.token = token;
		this.http = http;
	}

	public static boolean looksLikeToken(String token) {
		return token != null && TOKEN.matcher(token.strip()).matches();
	}

	/** Who the bot is: {@code id}, {@code username}, {@code first_name}. */
	public JsonNode getMe() {
		return call("getMe", Map.of(), Duration.ofSeconds(15));
	}

	/** Waits up to {@code timeoutSeconds} for new messages and button presses. */
	public JsonNode getUpdates(long offset, int timeoutSeconds) {
		return call("getUpdates", Map.of("offset", offset, "timeout", timeoutSeconds, "allowed_updates",
				List.of("message", "callback_query")), Duration.ofSeconds(timeoutSeconds + 15L));
	}

	public JsonNode sendMessage(long chatId, String text, Object replyMarkup) {
		Map<String, Object> p = new java.util.LinkedHashMap<>();
		p.put("chat_id", chatId);
		p.put("text", text);
		p.put("link_preview_options", Map.of("is_disabled", true));
		if (replyMarkup != null) {
			p.put("reply_markup", replyMarkup);
		}
		return call("sendMessage", p, Duration.ofSeconds(20));
	}

	public void sendTyping(long chatId) {
		call("sendChatAction", Map.of("chat_id", chatId, "action", "typing"), Duration.ofSeconds(10));
	}

	public void answerCallback(String callbackId, String text) {
		call("answerCallbackQuery", Map.of("callback_query_id", callbackId, "text", text), Duration.ofSeconds(10));
	}

	/** Replaces a message's text and takes its buttons away. */
	public void editMessage(long chatId, long messageId, String text) {
		call("editMessageText", Map.of("chat_id", chatId, "message_id", messageId, "text", clip(text)),
				Duration.ofSeconds(10));
	}

	public void setWebhook(String url, String secretToken) {
		call("setWebhook", Map.of("url", url, "secret_token", secretToken, "allowed_updates",
				List.of("message", "callback_query")), Duration.ofSeconds(20));
	}

	public void deleteWebhook() {
		call("deleteWebhook", Map.of(), Duration.ofSeconds(20));
	}

	/** Two buttons in a row: {@code [[label, data], [label, data]]}. */
	public static Map<String, Object> buttons(String yes, String yesData, String no, String noData) {
		return Map.of("inline_keyboard", List.of(List.of(Map.of("text", yes, "callback_data", yesData),
				Map.of("text", no, "callback_data", noData))));
	}

	/**
	 * Cuts a long answer into messages Telegram accepts, at a paragraph, a line or a space when
	 * there is one near the limit.
	 */
	public static List<String> split(String text, int max) {
		List<String> out = new ArrayList<>();
		String rest = text == null ? "" : text.strip();
		while (rest.length() > max) {
			int cut = rest.lastIndexOf("\n\n", max);
			if (cut < max / 2) {
				cut = rest.lastIndexOf('\n', max);
			}
			if (cut < max / 2) {
				cut = rest.lastIndexOf(' ', max);
			}
			if (cut < max / 2) {
				cut = max;
				if (Character.isHighSurrogate(rest.charAt(cut - 1))) {
					cut--;
				}
			}
			out.add(rest.substring(0, cut).strip());
			rest = rest.substring(cut).strip();
		}
		if (!rest.isEmpty()) {
			out.add(rest);
		}
		return out;
	}

	/**
	 * Calls a method and returns its {@code result}.
	 *
	 * @throws TelegramException when Telegram says no or cannot be reached
	 */
	public JsonNode call(String method, Map<String, Object> params, Duration timeout) {
		HttpRequest request = HttpRequest.newBuilder(URI.create(this.baseUrl + "/bot" + this.token + "/" + method))
			.timeout(timeout)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(params), StandardCharsets.UTF_8))
			.build();
		HttpResponse<String> response;
		try {
			response = this.http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new TelegramException(0, "Telegram cannot be reached: " + hide(describe(ex)));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new TelegramException(0, "Interrupted");
		}
		JsonNode body;
		try {
			body = JSON.readTree(response.body());
		}
		catch (RuntimeException ex) {
			throw new TelegramException(response.statusCode(), "Telegram answered HTTP " + response.statusCode());
		}
		if (!body.path("ok").asBoolean()) {
			int code = body.path("error_code").asInt(response.statusCode());
			String description = body.path("description").asString("");
			throw new TelegramException(code, hide(description.isBlank() ? "HTTP " + response.statusCode() : description));
		}
		return body.path("result");
	}

	private String hide(String message) {
		return this.token == null || this.token.isEmpty() || message == null ? message : message.replace(this.token, "***");
	}

	private static String describe(Throwable ex) {
		Throwable root = ex;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		return root.getMessage() == null || root.getMessage().isBlank() ? root.getClass().getSimpleName() : root.getMessage();
	}

	private static String clip(String s) {
		return s.length() > MAX_MESSAGE ? s.substring(0, MAX_MESSAGE - 1) + "…" : s;
	}

	/** Telegram said no ({@code code} is its error code: 401 bad token, 409 another client is polling...). */
	public static class TelegramException extends RuntimeException {

		private final int code;

		public TelegramException(int code, String message) {
			super(message);
			this.code = code;
		}

		public int code() {
			return this.code;
		}

	}

}
