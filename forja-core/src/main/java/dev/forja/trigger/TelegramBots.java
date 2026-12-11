package dev.forja.trigger;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import tools.jackson.databind.JsonNode;

import dev.forja.run.AgentRunner;
import dev.forja.run.ForjaEvent;
import dev.forja.secret.Secrets;

/**
 * The Telegram triggers: one bot per trigger with {@code telegram}, each message runs its agent.
 *
 * <ul>
 * <li>Long polling ({@code getUpdates}) by default: works without a public address. With
 * {@code webhook: true} and {@code forja.public-url}, Telegram calls {@code /forja/hooks/telegram/<name>}.</li>
 * <li>Each chat is a conversation of its own (session {@code tg-<chat id>}); {@code /novo} or
 * {@code /new} starts over, {@code /start} says hello.</li>
 * <li>Only the chats and users in {@code allow} get answers; anyone else gets a short reply with
 * their id (to be added) and nothing runs.</li>
 * <li>"typing…" while the agent works; long answers go in several messages (4096 characters each),
 * as plain text.</li>
 * <li>Tools under {@code confirm} and the human step of a flow become a message with
 * Approve / Decline buttons, wired to the same approvals the Studio answers.</li>
 * </ul>
 */
public class TelegramBots implements AutoCloseable {

	private static final Log log = LogFactory.getLog(TelegramBots.class);

	/** How long one answer may take before the bot gives up on it. */
	static final Duration RUN_TIMEOUT = Duration.ofMinutes(10);

	/** What the bot needs from the runner: small, so tests can stand in for it. */
	public interface Brain {

		Answer run(AgentRunner.Request request, Consumer<ForjaEvent> sink, Duration timeout);

		String confirm(String confirmationId, boolean approved);

		boolean approve(String approvalId, boolean approved, String comment);

		void forget(String agent, String session);

		static Brain of(AgentRunner runner) {
			return new Brain() {
				@Override
				public Answer run(AgentRunner.Request request, Consumer<ForjaEvent> sink, Duration timeout) {
					AgentRunner.Result r = runner.run(request, sink, timeout);
					return new Answer(r.completed(), r.output(), r.record().error());
				}

				@Override
				public String confirm(String id, boolean approved) {
					return runner.confirm(id, approved);
				}

				@Override
				public boolean approve(String id, boolean approved, String comment) {
					return runner.approve(id, approved, comment);
				}

				@Override
				public void forget(String agent, String session) {
					runner.forget(agent, session);
				}
			};
		}

	}

	public record Answer(boolean completed, String output, String error) {
	}

	/**
	 * How a bot is doing, for the Studio.
	 *
	 * @param state {@code connecting}, {@code connected} or {@code error}
	 * @param mode {@code polling} or {@code webhook}
	 */
	public record Status(String state, String mode, String username, String error, long lastMessageAt, String lastFrom,
			long messages) {
	}

	private final Triggers triggers;

	private final Brain brain;

	private final Secrets secrets;

	private final String apiUrl;

	private final String publicUrl;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "forja-telegram");
		t.setDaemon(true);
		return t;
	});

	private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

	private final Map<String, Bot> bots = new ConcurrentHashMap<>();

	/** Seconds a {@code getUpdates} call waits for news. */
	private int pollSeconds = 25;

	public TelegramBots(Triggers triggers, Brain brain, Secrets secrets, String apiUrl, String publicUrl) {
		this.triggers = triggers;
		this.brain = brain;
		this.secrets = secrets;
		this.apiUrl = apiUrl == null || apiUrl.isBlank() ? TelegramClient.DEFAULT_API_URL : apiUrl;
		this.publicUrl = publicUrl == null ? "" : publicUrl.strip().replaceAll("/+$", "");
	}

	/** Starts the bots and keeps them in step with the trigger files. */
	public void start() {
		this.triggers.onChange(() -> this.clock.execute(this::reconcile));
		this.clock.scheduleWithFixedDelay(this::reconcile, 0, 20, TimeUnit.SECONDS);
	}

	void setPollSeconds(int seconds) {
		this.pollSeconds = seconds;
	}

	public Optional<Status> status(String trigger) {
		Bot bot = this.bots.get(trigger);
		return bot == null ? Optional.empty() : Optional.of(bot.status());
	}

	/** Asks Telegram who a token belongs to, without keeping it: the Studio's "Check" button. */
	public JsonNode check(String token) {
		return new TelegramClient(this.apiUrl, token.strip(), this.http).getMe();
	}

	/** The bot token of a saved trigger, from the secrets. */
	public Optional<String> token(Triggers.Trigger t) {
		if (t.telegram() == null || t.telegram().secret() == null) {
			return Optional.empty();
		}
		return Optional.ofNullable(this.secrets.get(t.telegram().secret()));
	}

	/**
	 * An update Telegram delivered to {@code /forja/hooks/telegram/<name>}.
	 *
	 * @return false when no such bot is running
	 */
	public boolean deliver(String trigger, JsonNode update) {
		Bot bot = this.bots.get(trigger);
		if (bot == null) {
			return false;
		}
		bot.dispatch(update);
		return true;
	}

	/** Starts, restarts and stops bots so they match the triggers. */
	synchronized void reconcile() {
		try {
			Map<String, Triggers.Trigger> wanted = new java.util.HashMap<>();
			for (Triggers.Trigger t : this.triggers.list()) {
				if (!t.bot() || !t.enabled()) {
					continue;
				}
				if (t.telegram().token() != null && !t.telegram().token().isBlank()) {
					// a token written by hand into the file goes to the secrets, and out of the file
					try {
						this.triggers.save(t);
					}
					catch (RuntimeException ex) {
						log.warn("Telegram trigger " + t.name() + ": " + ex.getMessage());
					}
					continue;
				}
				wanted.put(t.name(), t);
			}
			for (String name : List.copyOf(this.bots.keySet())) {
				Triggers.Trigger t = wanted.get(name);
				Bot bot = this.bots.get(name);
				if (t == null || !bot.fingerprint().equals(fingerprint(t))) {
					bot.stop();
					this.bots.remove(name);
				}
			}
			wanted.forEach((name, t) -> this.bots.computeIfAbsent(name, n -> {
				Bot bot = new Bot(t, fingerprint(t), token(t).orElse(null));
				bot.start();
				return bot;
			}));
		}
		catch (RuntimeException ex) {
			log.warn("Telegram bots: " + ex.getMessage());
		}
	}

	private String fingerprint(Triggers.Trigger t) {
		String token = token(t).orElse("");
		return Objects.hash(token, t.agent(), t.flow(), t.telegram().allow(), t.telegram().viaWebhook(), t.token(),
				this.publicUrl) + "";
	}

	@Override
	public void close() {
		this.clock.shutdownNow();
		this.bots.values().forEach(Bot::stop);
		this.bots.clear();
		this.workers.shutdownNow();
	}

	/** One running bot. */
	private final class Bot {

		private final Triggers.Trigger trigger;

		private final String fingerprint;

		private final String token;

		private final TelegramClient client;

		private final boolean webhook;

		private volatile boolean stopped;

		private volatile Thread thread;

		private volatile String state = "connecting";

		private volatile String username = "";

		private volatile String error;

		private volatile long lastMessageAt;

		private volatile String lastFrom = "";

		private final java.util.concurrent.atomic.AtomicLong messages = new java.util.concurrent.atomic.AtomicLong();

		/** One queue per chat: its messages are answered in order, one at a time. */
		private final Map<Long, ExecutorService> chats = new ConcurrentHashMap<>();

		/** Buttons waiting for an answer, and the chat each was sent to. */
		private final Map<String, Long> pending = new ConcurrentHashMap<>();

		Bot(Triggers.Trigger trigger, String fingerprint, String token) {
			this.trigger = trigger;
			this.fingerprint = fingerprint;
			this.token = token;
			this.client = token == null ? null : new TelegramClient(TelegramBots.this.apiUrl, token, TelegramBots.this.http);
			this.webhook = trigger.telegram().viaWebhook() && !TelegramBots.this.publicUrl.isEmpty();
		}

		String fingerprint() {
			return this.fingerprint;
		}

		Status status() {
			return new Status(this.state, this.webhook ? "webhook" : "polling", this.username, this.error,
					this.lastMessageAt, this.lastFrom, this.messages.get());
		}

		void start() {
			if (this.client == null) {
				this.state = "error";
				this.error = "No bot token: paste it again (it is kept in the secrets as " + this.trigger.telegram().secret()
						+ ")";
				return;
			}
			this.thread = Thread.ofVirtual().name("forja-telegram-" + this.trigger.name()).start(this::loop);
		}

		void stop() {
			this.stopped = true;
			Thread t = this.thread;
			if (t != null) {
				t.interrupt();
			}
			this.chats.values().forEach(ExecutorService::shutdownNow);
		}

		private void loop() {
			long backoff = 1000;
			long offset = 0;
			boolean ready = false;
			while (!this.stopped) {
				try {
					if (!ready) {
						JsonNode me = this.client.getMe();
						this.username = me.path("username").asString("");
						if (this.webhook) {
							this.client.setWebhook(TelegramBots.this.publicUrl + "/forja/hooks/telegram/" + this.trigger.name(),
									this.trigger.token());
						}
						else {
							// getUpdates does not work while a webhook is set
							this.client.deleteWebhook();
						}
						ready = true;
						this.state = "connected";
						this.error = null;
						log.info("Telegram bot @" + this.username + " is up for " + this.trigger.target() + " ("
								+ (this.webhook ? "webhook" : "polling") + ")");
					}
					if (this.webhook) {
						Thread.sleep(Duration.ofMinutes(5));
						continue;
					}
					JsonNode updates = this.client.getUpdates(offset, TelegramBots.this.pollSeconds);
					for (JsonNode u : updates) {
						offset = Math.max(offset, u.path("update_id").asLong() + 1);
						dispatch(u);
					}
					this.state = "connected";
					this.error = null;
					backoff = 1000;
				}
				catch (InterruptedException ex) {
					return;
				}
				catch (RuntimeException ex) {
					if (this.stopped) {
						return;
					}
					this.state = "error";
					this.error = ex.getMessage();
					boolean badToken = ex instanceof TelegramClient.TelegramException te && (te.code() == 401 || te.code() == 404);
					try {
						Thread.sleep(badToken ? 60_000 : backoff);
					}
					catch (InterruptedException ie) {
						return;
					}
					backoff = Math.min(backoff * 2, 60_000);
				}
			}
		}

		void dispatch(JsonNode update) {
			if (update.has("callback_query")) {
				TelegramBots.this.workers.submit(() -> guard(() -> onButton(update.get("callback_query"))));
			}
			else if (update.has("message")) {
				JsonNode message = update.get("message");
				long chat = message.path("chat").path("id").asLong();
				this.chats.computeIfAbsent(chat, c -> Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()))
					.submit(() -> guard(() -> onMessage(message)));
			}
		}

		private void guard(Runnable work) {
			try {
				work.run();
			}
			catch (RuntimeException ex) {
				this.error = ex.getMessage();
				log.warn("Telegram bot " + this.trigger.name() + ": " + ex.getMessage());
			}
		}

		private void onMessage(JsonNode message) {
			long chat = message.path("chat").path("id").asLong();
			JsonNode from = message.path("from");
			Texts say = Texts.of(from.path("language_code").asString(""));
			this.lastMessageAt = System.currentTimeMillis();
			this.lastFrom = from.has("username") ? "@" + from.path("username").asString()
					: from.path("first_name").asString(String.valueOf(chat));
			this.messages.incrementAndGet();
			if (!allowed(chat, from)) {
				send(chat, say.privateBot(from.path("id").asLong(chat)));
				return;
			}
			String text = message.path("text").asString(message.path("caption").asString("")).strip();
			if (text.isEmpty()) {
				send(chat, say.textOnly());
				return;
			}
			String command = text.startsWith("/") ? text.split("\\s+", 2)[0].replaceAll("@.*$", "").toLowerCase(Locale.ROOT)
					: "";
			String session = "tg-" + chat;
			String agent = this.trigger.flow() == null ? this.trigger.agent() : null;
			switch (command) {
				case "/start" -> {
					send(chat, say.hello(this.trigger.flow() != null ? this.trigger.flow() : this.trigger.agent()));
					return;
				}
				case "/novo", "/new", "/reset" -> {
					if (agent != null) {
						TelegramBots.this.brain.forget(agent, session);
					}
					send(chat, say.reset());
					return;
				}
				default -> {
				}
			}
			String source = "trigger:" + this.trigger.name();
			AgentRunner.Request request = agent != null ? AgentRunner.Request.agent(agent, session, text, List.of(), source)
					: AgentRunner.Request.flow(this.trigger.flow(), text, source);
			List<Map<String, Object>> confirms = Collections.synchronizedList(new ArrayList<>());
			// "typing…" lasts 5 s on Telegram: say it again every 4 s, off the clock thread
			ScheduledFuture<?> typing = TelegramBots.this.clock.scheduleAtFixedRate(
					() -> TelegramBots.this.workers.submit(() -> {
						try {
							this.client.sendTyping(chat);
						}
						catch (RuntimeException ex) {
							// only a courtesy
						}
					}), 0, 4, TimeUnit.SECONDS);
			Answer answer;
			try {
				answer = TelegramBots.this.brain.run(request, e -> {
					if ("confirm.required".equals(e.type())) {
						confirms.add(e.data());
					}
					else if ("approve.required".equals(e.type())) {
						// a flow waits for this answer: ask now
						String id = String.valueOf(e.data().get("id"));
						ask(chat, say.approval(String.valueOf(e.data().get("question")), String.valueOf(e.data().get("content"))),
								say, "a:" + id);
					}
				}, RUN_TIMEOUT);
			}
			finally {
				typing.cancel(false);
			}
			String reply = answer.completed() ? answer.output() : say.failed();
			if (reply == null || reply.isBlank()) {
				reply = confirms.isEmpty() ? say.empty() : "";
			}
			for (String part : TelegramClient.split(reply, TelegramClient.MAX_MESSAGE)) {
				send(chat, part);
			}
			for (Map<String, Object> c : confirms) {
				ask(chat, say.confirm(this.trigger.agent(), String.valueOf(c.get("tool")), String.valueOf(c.get("arguments"))),
						say, "c:" + c.get("id"));
			}
		}

		/** A message with Approve / Decline under it. */
		private void ask(long chat, String text, Texts say, String key) {
			this.pending.put(key, chat);
			this.client.sendMessage(chat, clip(text), TelegramClient.buttons(say.approve(), key + ":y", say.decline(), key + ":n"));
		}

		private void onButton(JsonNode query) {
			String queryId = query.path("id").asString();
			JsonNode from = query.path("from");
			Texts say = Texts.of(from.path("language_code").asString(""));
			JsonNode message = query.path("message");
			long chat = message.path("chat").path("id").asLong();
			if (!allowed(chat, from)) {
				this.client.answerCallback(queryId, say.notAllowed());
				return;
			}
			String data = query.path("data").asString("");
			int last = data.lastIndexOf(':');
			if (last < 0) {
				this.client.answerCallback(queryId, say.already());
				return;
			}
			String key = data.substring(0, last);
			boolean yes = data.endsWith(":y");
			Long owner = this.pending.get(key);
			if (owner == null || owner != chat) {
				this.client.answerCallback(queryId, say.already());
				return;
			}
			this.pending.remove(key);
			String id = key.substring(2);
			String result = null;
			try {
				if (key.startsWith("c:")) {
					result = TelegramBots.this.brain.confirm(id, yes);
				}
				else if (!TelegramBots.this.brain.approve(id, yes, "")) {
					throw new IllegalArgumentException("gone");
				}
			}
			catch (IllegalArgumentException ex) {
				this.client.answerCallback(queryId, say.already());
				return;
			}
			this.client.answerCallback(queryId, yes ? say.approved() : say.declined());
			String who = from.has("username") ? " (@" + from.path("username").asString() + ")" : "";
			try {
				this.client.editMessage(chat, message.path("message_id").asLong(),
						message.path("text").asString("") + "\n\n" + (yes ? say.approved() : say.declined()) + who);
			}
			catch (RuntimeException ex) {
				// the answer counts even if the old message cannot change
			}
			if (key.startsWith("c:")) {
				send(chat, yes ? say.done(result) : say.notDone());
			}
		}

		private boolean allowed(long chat, JsonNode from) {
			List<String> allow = this.trigger.telegram().allow();
			String user = from.path("id").asString("");
			String name = from.has("username") ? "@" + from.path("username").asString().toLowerCase(Locale.ROOT) : null;
			for (String a : allow) {
				if (a.equals("*") || a.equals(String.valueOf(chat)) || a.equals(user)
						|| (name != null && a.toLowerCase(Locale.ROOT).equals(name))) {
					return true;
				}
			}
			return false;
		}

		private void send(long chat, String text) {
			if (text != null && !text.isBlank()) {
				this.client.sendMessage(chat, clip(text), null);
			}
		}

		private static String clip(String s) {
			return s.length() > TelegramClient.MAX_MESSAGE ? s.substring(0, TelegramClient.MAX_MESSAGE - 1) + "…" : s;
		}

	}

	/** What the bot itself says, in Portuguese for Portuguese speakers and in English for everyone else. */
	record Texts(boolean pt) {

		static Texts of(String languageCode) {
			return new Texts(languageCode != null && languageCode.toLowerCase(Locale.ROOT).startsWith("pt"));
		}

		String privateBot(long id) {
			return this.pt ? "Este bot é privado. Peça acesso a quem cuida dele e informe seu id: " + id
					: "This bot is private. Ask its owner for access and give them your id: " + id;
		}

		String hello(String agent) {
			return this.pt ? "Oi! Aqui é " + agent + ". Mande sua mensagem.\n/novo começa uma conversa nova."
					: "Hi! This is " + agent + ". Send me a message.\n/new starts a new conversation.";
		}

		String reset() {
			return this.pt ? "Pronto: conversa nova." : "Done: a new conversation.";
		}

		String textOnly() {
			return this.pt ? "Por enquanto eu só leio mensagens de texto." : "For now I only read text messages.";
		}

		String failed() {
			return this.pt ? "Não consegui responder agora. Tente de novo daqui a pouco."
					: "I could not answer this time. Please try again in a moment.";
		}

		String empty() {
			return this.pt ? "(sem resposta)" : "(no answer)";
		}

		String confirm(String agent, String tool, String arguments) {
			String args = arguments == null || arguments.isBlank() || "null".equals(arguments) ? "" : "\n" + arguments;
			return (this.pt ? (agent == null ? "O agente" : agent) + " quer fazer isto:\n" : (agent == null ? "The agent" : agent)
					+ " wants to do this:\n") + tool + args + (this.pt ? "\n\nAprova?" : "\n\nApprove?");
		}

		String approval(String question, String content) {
			String c = content == null || content.isBlank() || "null".equals(content) ? ""
					: "\n\n" + (content.length() > 3000 ? content.substring(0, 3000) + "…" : content);
			return question + c;
		}

		String approve() {
			return this.pt ? "✅ Aprovar" : "✅ Approve";
		}

		String decline() {
			return this.pt ? "❌ Recusar" : "❌ Decline";
		}

		String approved() {
			return this.pt ? "✅ Aprovado" : "✅ Approved";
		}

		String declined() {
			return this.pt ? "❌ Recusado" : "❌ Declined";
		}

		String done(String result) {
			return (this.pt ? "Feito: " : "Done: ") + (result == null ? "" : result);
		}

		String notDone() {
			return this.pt ? "Ok, não fiz." : "Ok, I did not do it.";
		}

		String already() {
			return this.pt ? "Isso já foi respondido." : "That was already answered.";
		}

		String notAllowed() {
			return this.pt ? "Sem permissão." : "Not allowed.";
		}

	}

}
