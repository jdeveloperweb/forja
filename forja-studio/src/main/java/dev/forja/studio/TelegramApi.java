package dev.forja.studio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dev.forja.trigger.TelegramBots;
import dev.forja.trigger.TelegramClient;
import dev.forja.trigger.Triggers;

/**
 * The Telegram triggers: how each bot is doing, checking a token before saving it, and the
 * address Telegram calls in webhook mode. Tokens only come in, never go out.
 */
@RestController
public class TelegramApi {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ObjectProvider<TelegramBots> bots;

	private final Triggers triggers;

	public TelegramApi(ObjectProvider<TelegramBots> bots, Triggers triggers) {
		this.bots = bots;
		this.triggers = triggers;
	}

	/** Each bot's state: connected or error, its @username, the last message. */
	@GetMapping("/forja/api/triggers/telegram/status")
	public Map<String, Object> status() {
		Map<String, Object> out = new LinkedHashMap<>();
		TelegramBots b = this.bots.getIfAvailable();
		for (Triggers.Trigger t : this.triggers.list()) {
			if (!t.bot()) {
				continue;
			}
			Object s = !t.enabled() ? Map.of("state", "off")
					: b == null ? Map.of("state", "error", "error", "Telegram is turned off (forja.telegram.enabled=false)")
							: b.status(t.name()).<Object>map(x -> x).orElse(Map.of("state", "connecting"));
			out.put(t.name(), s);
		}
		return out;
	}

	/**
	 * Asks Telegram who a bot is ({@code getMe}), only when someone clicks "Check": with a
	 * {@code token} just pasted, or with the saved one of {@code trigger}. Nothing is stored.
	 */
	@PostMapping("/forja/api/triggers/telegram/check")
	public ResponseEntity<Map<String, Object>> check(@RequestBody Map<String, String> body) {
		TelegramBots b = this.bots.getIfAvailable();
		if (b == null) {
			return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(Map.of("ok", false, "error", "Telegram is turned off (forja.telegram.enabled=false)"));
		}
		String token = body.get("token");
		if (token == null || token.isBlank()) {
			String name = body.getOrDefault("trigger", "");
			token = this.triggers.find(name).flatMap(b::token).orElse(null);
			if (token == null) {
				return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "Paste the bot token first"));
			}
		}
		else if (!TelegramClient.looksLikeToken(token)) {
			return ResponseEntity.badRequest()
				.body(Map.of("ok", false, "error", "That does not look like a bot token (123456:ABC…): copy it from @BotFather"));
		}
		try {
			JsonNode me = b.check(token);
			return ResponseEntity.ok(Map.of("ok", true, "username", me.path("username").asString(""), "name",
					me.path("first_name").asString("")));
		}
		catch (TelegramClient.TelegramException ex) {
			String error = ex.code() == 401 || ex.code() == 404 ? "Telegram does not know this token: copy it again from @BotFather"
					: ex.getMessage();
			return ResponseEntity.ok(Map.of("ok", false, "error", error));
		}
	}

	/**
	 * Where Telegram delivers updates in webhook mode. It sends the trigger's token in
	 * {@code X-Telegram-Bot-Api-Secret-Token}; anything else is a 404.
	 */
	@PostMapping("/forja/hooks/telegram/{name}")
	public ResponseEntity<Void> hook(@PathVariable String name,
			@RequestHeader(name = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
			@RequestBody(required = false) String body) {
		Triggers.Trigger t = this.triggers.find(name).orElse(null);
		TelegramBots b = this.bots.getIfAvailable();
		if (t == null || !t.bot() || b == null || secret == null || t.token() == null
				|| !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8), t.token().getBytes(StandardCharsets.UTF_8))) {
			return ResponseEntity.notFound().build();
		}
		JsonNode update;
		try {
			update = JSON.readTree(body == null ? "{}" : body);
		}
		catch (RuntimeException ex) {
			return ResponseEntity.badRequest().build();
		}
		return b.deliver(name, update) ? ResponseEntity.ok().build() : ResponseEntity.status(HttpStatus.CONFLICT).build();
	}

}
