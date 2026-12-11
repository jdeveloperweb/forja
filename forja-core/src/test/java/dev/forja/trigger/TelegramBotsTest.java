package dev.forja.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dev.forja.config.ForjaDatabase;
import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.secret.Secrets;

/** A bot against a Bot API of our own: nothing here talks to api.telegram.org. */
class TelegramBotsTest {

	static final String TOKEN = "123456789:AAFakeTokenForTestsOnly_abcdefghij";

	static final long CHAT = 1001;

	static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	Path dir;

	HttpServer server;

	/** Every call the bot made: method and JSON body. */
	final List<Map.Entry<String, JsonNode>> calls = new CopyOnWriteArrayList<>();

	/** What the next getUpdates returns. */
	final BlockingQueue<String> updates = new LinkedBlockingQueue<>();

	long updateId = 1;

	FakeBrain brain = new FakeBrain();

	Triggers triggers;

	Secrets secrets;

	TelegramBots bots;

	@BeforeEach
	void setUp() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		this.server.createContext("/", exchange -> {
			String path = exchange.getRequestURI().getPath();
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			String result;
			if (!path.startsWith("/bot" + TOKEN + "/")) {
				respond(exchange, 401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}");
				return;
			}
			String method = path.substring(path.lastIndexOf('/') + 1);
			this.calls.add(Map.entry(method, JSON.readTree(body.isBlank() ? "{}" : body)));
			switch (method) {
				case "getMe" -> result = "{\"id\":42,\"is_bot\":true,\"first_name\":\"Forja\",\"username\":\"forja_test_bot\"}";
				case "getUpdates" -> {
					String next = null;
					try {
						next = this.updates.poll(300, TimeUnit.MILLISECONDS);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
					result = next == null ? "[]" : "[" + next + "]";
				}
				case "sendMessage" -> result = "{\"message_id\":" + (500 + this.calls.size()) + "}";
				default -> result = "true";
			}
			respond(exchange, 200, "{\"ok\":true,\"result\":" + result + "}");
		});
		this.server.start();
		ForjaDatabase db = new ForjaDatabase(this.dir.resolve("data"));
		this.secrets = new Secrets(db.jdbc());
		this.triggers = new Triggers(this.dir.resolve("triggers"), null);
		this.triggers.setSecrets(this.secrets);
		this.bots = new TelegramBots(this.triggers, this.brain, this.secrets,
				"http://127.0.0.1:" + this.server.getAddress().getPort(), "");
		this.bots.setPollSeconds(1);
	}

	@AfterEach
	void tearDown() {
		this.bots.close();
		this.triggers.close();
		this.server.stop(0);
	}

	private static void respond(com.sun.net.httpserver.HttpExchange exchange, int code, String json) throws IOException {
		byte[] b = json.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(code, b.length);
		exchange.getResponseBody().write(b);
		exchange.close();
	}

	private void startBot(List<String> allow) {
		this.triggers.save(new Triggers.Trigger("bot", null, "assistant", null, null, null, true, null,
				new Triggers.Telegram(TOKEN, null, allow, null)));
		this.bots.reconcile();
		waitFor(() -> this.bots.status("bot").map(s -> s.state().equals("connected")).orElse(false));
	}

	private void message(long from, String username, String text) {
		this.updates.add("{\"update_id\":" + (this.updateId++) + ",\"message\":{\"message_id\":7,\"chat\":{\"id\":" + CHAT
				+ ",\"type\":\"private\"},\"from\":{\"id\":" + from + ",\"is_bot\":false,\"first_name\":\"Maria\""
				+ (username == null ? "" : ",\"username\":\"" + username + "\"") + ",\"language_code\":\"pt-br\"},\"text\":"
				+ JSON.writeValueAsString(text) + "}}");
	}

	private void press(String data, long messageId) {
		this.updates.add("{\"update_id\":" + (this.updateId++) + ",\"callback_query\":{\"id\":\"cb1\",\"from\":{\"id\":7,"
				+ "\"username\":\"maria\",\"language_code\":\"pt-br\"},\"message\":{\"message_id\":" + messageId
				+ ",\"chat\":{\"id\":" + CHAT + "},\"text\":\"assistant quer fazer isto\"},\"data\":\"" + data + "\"}}");
	}

	private List<JsonNode> sent(String method) {
		return this.calls.stream().filter(c -> c.getKey().equals(method)).map(Map.Entry::getValue).toList();
	}

	private List<String> texts() {
		return sent("sendMessage").stream().map(n -> n.path("text").asString()).toList();
	}

	private static void waitFor(java.util.function.BooleanSupplier condition) {
		long end = System.currentTimeMillis() + 10_000;
		while (!condition.getAsBoolean()) {
			if (System.currentTimeMillis() > end) {
				throw new AssertionError("timed out waiting");
			}
			try {
				Thread.sleep(25);
			}
			catch (InterruptedException ex) {
				throw new AssertionError(ex);
			}
		}
	}

	@Test
	void theTokenGoesToTheSecretsNeverToTheFile() throws IOException {
		startBot(List.of("7"));
		String yaml = Files.readString(this.dir.resolve("triggers/bot.yaml"));
		assertThat(yaml).doesNotContain(TOKEN).contains("secret: telegram.bot").contains("telegram:");
		assertThat(this.secrets.get("telegram.bot")).isEqualTo(TOKEN);
		Triggers.Trigger t = this.triggers.find("bot").orElseThrow();
		assertThat(t.bot()).isTrue();
		assertThat(t.webhook()).isFalse();
		assertThat(this.triggers.next(t)).isEmpty();
		// saving again without a token keeps the one in the secrets
		this.triggers.save(t);
		assertThat(this.secrets.get("telegram.bot")).isEqualTo(TOKEN);
		assertThat(this.bots.status("bot").orElseThrow().username()).isEqualTo("forja_test_bot");
		assertThatThrownBy(() -> this.triggers.save(new Triggers.Trigger("other", null, "assistant", null, null, null, true,
				null, new Triggers.Telegram("not a token", null, List.of(), null)))).hasMessageContaining("BotFather");
		assertThatThrownBy(() -> this.triggers.save(new Triggers.Trigger("other", null, "assistant", null, null, null, true,
				null, new Triggers.Telegram(null, null, List.of(), null)))).hasMessageContaining("Paste the bot token");
		// polling, not webhook: the webhook is cleared first
		assertThat(sent("deleteWebhook")).hasSize(1);
		assertThat(this.calls.toString()).doesNotContain(TOKEN);
	}

	@Test
	void eachChatIsAConversationAndTheAnswerComesBack() {
		this.brain.answer = "Anotado: comprar pão.";
		startBot(List.of("@Maria"));
		message(7, "maria", "Anote: comprar pão");
		waitFor(() -> texts().contains("Anotado: comprar pão."));
		AgentRunner.Request r = this.brain.requests.get(0);
		assertThat(r.agent()).isEqualTo("assistant");
		assertThat(r.session()).isEqualTo("tg-" + CHAT);
		assertThat(r.text()).isEqualTo("Anote: comprar pão");
		assertThat(r.source()).isEqualTo("trigger:bot");
		assertThat(sent("sendChatAction")).isNotEmpty()
			.allSatisfy(n -> assertThat(n.path("action").asString()).isEqualTo("typing"));
		assertThat(sent("sendMessage").get(0).has("parse_mode")).isFalse(); // plain text: nothing to escape
		TelegramBots.Status status = this.bots.status("bot").orElseThrow();
		assertThat(status.lastFrom()).isEqualTo("@maria");
		assertThat(status.messages()).isEqualTo(1);
		assertThat(status.lastMessageAt()).isPositive();
	}

	@Test
	void strangersGetTheirIdAndNothingRuns() {
		startBot(List.of("7"));
		message(99, "intruso", "me dá acesso");
		waitFor(() -> !texts().isEmpty());
		assertThat(texts().get(0)).contains("privado").contains("99");
		assertThat(this.brain.requests).isEmpty();
	}

	@Test
	void startAndNovoAreCommands() {
		startBot(List.of("*"));
		message(7, null, "/start");
		message(7, null, "/novo@forja_test_bot");
		waitFor(() -> texts().size() == 2);
		assertThat(texts().get(0)).contains("assistant").contains("/novo");
		assertThat(texts().get(1)).contains("conversa nova");
		assertThat(this.brain.forgotten).containsExactly("assistant:tg-" + CHAT);
		assertThat(this.brain.requests).isEmpty();
	}

	@Test
	void longAnswersAreSplitAtTheLimit() {
		StringBuilder longText = new StringBuilder();
		for (int i = 0; i < 300; i++) {
			longText.append("Parágrafo ").append(i).append(": ").append("texto ".repeat(4)).append("\n\n");
		}
		this.brain.answer = longText.toString();
		startBot(List.of("7"));
		message(7, null, "conta tudo");
		waitFor(() -> String.join("", texts()).replaceAll("\\s", "").length() == longText.toString().replaceAll("\\s", "").length());
		assertThat(texts()).hasSizeGreaterThan(1).allSatisfy(t -> assertThat(t.length()).isLessThanOrEqualTo(4096));
		assertThat(texts().get(1)).startsWith("Parágrafo");
	}

	@Test
	void anActionThatNeedsAYesBecomesButtons() {
		this.brain.answer = "Vou mandar a mensagem assim que você aprovar.";
		this.brain.events = sink -> sink.accept(new ForjaEvent("confirm.required", 10,
				Map.of("id", "conf-1", "tool", "sendMessage", "arguments", "{\"to\":\"Ana\"}")));
		startBot(List.of("7"));
		message(7, "maria", "manda oi para a Ana");
		waitFor(() -> sent("sendMessage").size() == 2);
		JsonNode question = sent("sendMessage").get(1);
		assertThat(texts().get(0)).isEqualTo("Vou mandar a mensagem assim que você aprovar.");
		assertThat(question.path("text").asString()).contains("sendMessage").contains("Ana").contains("Aprova?");
		JsonNode row = question.path("reply_markup").path("inline_keyboard").get(0);
		assertThat(row.get(0).path("callback_data").asString()).isEqualTo("c:conf-1:y");
		assertThat(row.get(1).path("callback_data").asString()).isEqualTo("c:conf-1:n");

		press("c:conf-1:y", 77);
		waitFor(() -> texts().size() == 3);
		assertThat(this.brain.confirmed).containsExactly("conf-1=true");
		assertThat(sent("answerCallbackQuery").get(0).path("text").asString()).contains("Aprovado");
		assertThat(sent("editMessageText").get(0).path("text").asString()).contains("Aprovado").contains("@maria");
		assertThat(texts().get(2)).isEqualTo("Feito: Message sent to Ana.");

		// the same button again does nothing twice
		press("c:conf-1:y", 77);
		waitFor(() -> sent("answerCallbackQuery").size() == 2);
		assertThat(sent("answerCallbackQuery").get(1).path("text").asString()).contains("já foi respondido");
		assertThat(this.brain.confirmed).hasSize(1);
	}

	@Test
	void aFlowWaitingForApprovalAsksDuringTheRun() {
		this.brain.events = sink -> {
			sink.accept(new ForjaEvent("approve.required", 5, Map.of("id", "ap-9", "question", "Publicar o post?",
					"content", "Rascunho do post")));
			waitFor(() -> !this.brain.approved.isEmpty());
		};
		this.brain.answer = "Publicado.";
		startBot(List.of("7"));
		message(7, null, "escreve um post");
		waitFor(() -> texts().size() == 1);
		assertThat(texts().get(0)).contains("Publicar o post?").contains("Rascunho do post");
		press("a:ap-9:n", 78);
		waitFor(() -> texts().contains("Publicado."));
		assertThat(this.brain.approved).containsExactly("ap-9=false");
	}

	@Test
	void aWrongTokenIsAnErrorWithoutTheToken() {
		this.secrets.put("telegram.bad", "999:wrongwrongwrongwrongwrongwrong");
		this.triggers.save(new Triggers.Trigger("bad", null, "assistant", null, null, null, true, null,
				new Triggers.Telegram(null, "telegram.bad", List.of("*"), null)));
		this.bots.reconcile();
		waitFor(() -> this.bots.status("bad").map(s -> s.state().equals("error")).orElse(false));
		assertThat(this.bots.status("bad").orElseThrow().error()).contains("Unauthorized").doesNotContain("wrongwrong");
		assertThatThrownBy(() -> this.bots.check("999:wrongwrongwrongwrongwrongwrong"))
			.isInstanceOf(TelegramClient.TelegramException.class)
			.satisfies(ex -> assertThat(((TelegramClient.TelegramException) ex).code()).isEqualTo(401));
		assertThat(this.bots.check(TOKEN).path("username").asString()).isEqualTo("forja_test_bot");
	}

	@Test
	void turningATriggerOffStopsItsBot() {
		startBot(List.of("7"));
		Triggers.Trigger t = this.triggers.find("bot").orElseThrow();
		this.triggers.save(new Triggers.Trigger(t.name(), null, t.agent(), null, null, null, false, t.token(), t.telegram()));
		this.bots.reconcile();
		assertThat(this.bots.status("bot")).isEmpty();
	}

	@Test
	void splitsAtParagraphsLinesOrSpaces() {
		assertThat(TelegramClient.split("a".repeat(10), 4096)).containsExactly("a".repeat(10));
		List<String> parts = TelegramClient.split("x".repeat(3000) + "\n\n" + "y".repeat(3000), 4096);
		assertThat(parts).containsExactly("x".repeat(3000), "y".repeat(3000));
		assertThat(TelegramClient.split("z".repeat(9000), 4096)).extracting(String::length).containsExactly(4096, 4096, 808);
		assertThat(TelegramClient.looksLikeToken(TOKEN)).isTrue();
		assertThat(TelegramClient.looksLikeToken("hello")).isFalse();
	}

	/** Stands in for the runner: records what it was asked and answers at once. */
	static class FakeBrain implements TelegramBots.Brain {

		final List<AgentRunner.Request> requests = new CopyOnWriteArrayList<>();

		final List<String> forgotten = new CopyOnWriteArrayList<>();

		final List<String> confirmed = new CopyOnWriteArrayList<>();

		final List<String> approved = new CopyOnWriteArrayList<>();

		volatile String answer = "ok";

		volatile Consumer<Consumer<ForjaEvent>> events = sink -> {
		};

		@Override
		public TelegramBots.Answer run(AgentRunner.Request request, Consumer<ForjaEvent> sink, Duration timeout) {
			this.requests.add(request);
			try {
				Thread.sleep(50);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			this.events.accept(sink);
			return new TelegramBots.Answer(true, this.answer, null);
		}

		@Override
		public String confirm(String id, boolean approved) {
			this.confirmed.add(id + "=" + approved);
			return approved ? "Message sent to Ana." : "Cancelled.";
		}

		@Override
		public boolean approve(String id, boolean approved, String comment) {
			this.approved.add(id + "=" + approved);
			return true;
		}

		@Override
		public void forget(String agent, String session) {
			this.forgotten.add(agent + ":" + session);
		}

	}

}
