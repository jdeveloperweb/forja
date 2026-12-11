package dev.forja.trigger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.scheduling.support.CronExpression;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

import dev.forja.run.AgentRunner;
import dev.forja.secret.Secrets;

/**
 * What starts a run without anyone typing: a schedule (cron) or a webhook another system calls.
 * One {@code triggers/<name>.yaml} per trigger:
 *
 * <pre>
 * name: daily-report
 * agent: assistant          # or flow: write-a-post
 * schedule: "0 0 8 * * MON-FRI"
 * text: Summarize what is due today ({{date}}).
 * </pre>
 *
 * A trigger without {@code schedule} is a webhook: {@code POST /forja/hooks/<name>} with its
 * token runs it, and the request body fills {@code {{body}}} in the text.
 *
 * <p>A trigger with {@code telegram} is a Telegram bot ({@link TelegramBots}): each message runs
 * the agent, in a conversation per chat. Its token lives in the secrets, never in the file:
 *
 * <pre>
 * name: support-bot
 * agent: assistant
 * telegram:
 *   secret: telegram.support-bot   # the secret that holds the bot token
 *   allow: [123456789, "@maria"]   # chats or users that may talk to it; "*" = anyone
 * </pre>
 */
public class Triggers implements AutoCloseable {

	private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

	private static final YAMLMapper YAML = YAMLMapper.builder()
		.disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
		.enable(YAMLWriteFeature.MINIMIZE_QUOTES)
		.enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	/**
	 * @param schedule a cron expression with seconds (Spring style: second minute hour day month weekday);
	 * empty for a webhook
	 * @param text what the agent receives; {@code {{body}}}, {@code {{date}}} and {@code {{now}}} are filled in
	 * @param token the secret a webhook call must carry (made when missing)
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Trigger(String name, String description, String agent, String flow, String schedule, String text,
			Boolean enabled, String token, Telegram telegram) {

		public Trigger {
			enabled = enabled == null || enabled;
		}

		public Trigger(String name, String description, String agent, String flow, String schedule, String text,
				Boolean enabled, String token) {
			this(name, description, agent, flow, schedule, text, enabled, token, null);
		}

		public boolean webhook() {
			return (this.schedule == null || this.schedule.isBlank()) && this.telegram == null;
		}

		/** A Telegram bot: each message that reaches it runs the agent. */
		public boolean bot() {
			return this.telegram != null;
		}

		public String target() {
			return this.flow != null && !this.flow.isBlank() ? "flow:" + this.flow : this.agent;
		}

	}

	/**
	 * A Telegram bot.
	 *
	 * @param token the bot token, only on its way in: saving moves it into the secrets and the
	 * file keeps just {@code secret}
	 * @param secret the name of the secret (or environment variable) with the token
	 * @param allow who may talk to it: chat or user ids, {@code @username}s, or {@code "*"} for anyone.
	 * Empty: nobody yet (the bot answers with the id to add)
	 * @param webhook receive messages through {@code forja.public-url} instead of polling
	 */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	public record Telegram(String token, String secret, List<String> allow, Boolean webhook) {

		public Telegram {
			allow = allow == null ? List.of() : allow.stream().map(String::valueOf).map(String::strip)
				.filter(a -> !a.isEmpty()).distinct().toList();
		}

		public boolean viaWebhook() {
			return Boolean.TRUE.equals(this.webhook);
		}

	}

	/** What happened the last time a trigger fired. */
	public record Fired(String trigger, long at, String runId, String status, String error) {
	}

	private final Path dir;

	private final AgentRunner runner;

	private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "forja-triggers");
		t.setDaemon(true);
		return t;
	});

	private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

	private final Map<String, ZonedDateTime> nextFire = new ConcurrentHashMap<>();

	/** Told each time a trigger fires (the audit trail listens). */
	private volatile java.util.function.Consumer<Trigger> onFire = t -> {
	};

	private final Map<String, Fired> lastFired = new ConcurrentHashMap<>();

	private Secrets secrets;

	private final List<Runnable> changeListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

	public Triggers(Path dir, AgentRunner runner) {
		this.dir = dir;
		this.runner = runner;
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.clock.scheduleWithFixedDelay(this::tick, 15, 15, TimeUnit.SECONDS);
	}

	public List<Trigger> list() {
		List<Trigger> out = new ArrayList<>();
		try (Stream<Path> files = Files.list(this.dir)) {
			files.filter(f -> f.toString().endsWith(".yaml")).sorted().forEach(f -> {
				try {
					out.add(parse(Files.readString(f, StandardCharsets.UTF_8)));
				}
				catch (RuntimeException | IOException ex) {
					// a broken file does not hide the others
				}
			});
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return out;
	}

	/** Where Telegram bot tokens go. */
	public void setSecrets(Secrets secrets) {
		this.secrets = secrets;
	}

	/** Called after a trigger is saved or deleted (the Telegram bots start and stop). */
	public void onChange(Runnable listener) {
		this.changeListeners.add(listener);
	}

	/** The secret that keeps a Telegram trigger's bot token, unless it names another. */
	public static String telegramSecret(String trigger) {
		return "telegram." + trigger;
	}

	public Optional<Trigger> find(String name) {
		return list().stream().filter(t -> t.name().equals(name)).findFirst();
	}

	public Trigger save(Trigger t) {
		if (t.name() == null || !VALID_NAME.matcher(t.name()).matches()) {
			throw new IllegalArgumentException("A trigger needs a name made of lowercase letters, digits and dashes");
		}
		if ((t.agent() == null || t.agent().isBlank()) && (t.flow() == null || t.flow().isBlank())) {
			throw new IllegalArgumentException("A trigger needs an agent or a flow to run");
		}
		if (!t.webhook() && !t.bot()) {
			try {
				CronExpression.parse(t.schedule().strip());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("The schedule is not a valid cron (second minute hour day month weekday): "
						+ ex.getMessage());
			}
		}
		Telegram telegram = t.telegram() == null ? null : saveTelegram(t);
		String token = t.token() == null || t.token().isBlank() ? newToken() : t.token();
		Trigger saved = new Trigger(t.name(), t.description(), blankToNull(t.agent()), blankToNull(t.flow()),
				telegram != null ? null : blankToNull(t.schedule()), t.text(), t.enabled(), token, telegram);
		try {
			Files.writeString(this.dir.resolve(saved.name() + ".yaml"), YAML.writeValueAsString(saved), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.nextFire.remove(saved.name());
		changed();
		return saved;
	}

	/** Puts a new bot token in the secrets; the file only names the secret. */
	private Telegram saveTelegram(Trigger t) {
		Telegram tg = t.telegram();
		String secret = blankToNull(tg.secret()) == null ? telegramSecret(t.name()) : tg.secret().strip();
		String token = blankToNull(tg.token());
		if (token != null) {
			if (!TelegramClient.looksLikeToken(token)) {
				throw new IllegalArgumentException("That does not look like a bot token (123456:ABC…): copy it from @BotFather");
			}
			if (this.secrets == null) {
				throw new IllegalStateException("No secrets store to keep the bot token in");
			}
			this.secrets.put(secret, token);
		}
		else if (this.secrets != null && this.secrets.get(secret) == null) {
			throw new IllegalArgumentException("Paste the bot token (from @BotFather): it is kept in the secrets as " + secret);
		}
		return new Telegram(null, secret, tg.allow(), tg.viaWebhook() ? Boolean.TRUE : null);
	}

	private void changed() {
		for (Runnable r : this.changeListeners) {
			try {
				r.run();
			}
			catch (RuntimeException ex) {
				// a listener never stops a save
			}
		}
	}

	public void delete(String name) {
		if (!VALID_NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("Invalid trigger name: " + name);
		}
		try {
			Files.deleteIfExists(this.dir.resolve(name + ".yaml"));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.nextFire.remove(name);
		changed();
	}

	public Trigger parse(String text) {
		return YAML.readValue(text, Trigger.class);
	}

	public Optional<Fired> lastFired(String name) {
		return Optional.ofNullable(this.lastFired.get(name));
	}

	/** When a scheduled trigger fires next; empty for a webhook or a disabled one. */
	public Optional<ZonedDateTime> next(Trigger t) {
		if (t.webhook() || t.bot() || !t.enabled()) {
			return Optional.empty();
		}
		try {
			return Optional.ofNullable(CronExpression.parse(t.schedule().strip()).next(ZonedDateTime.now()));
		}
		catch (RuntimeException ex) {
			return Optional.empty();
		}
	}

	/** Called each time a trigger fires, before its run starts. */
	public void onFire(java.util.function.Consumer<Trigger> listener) {
		this.onFire = listener == null ? t -> {
		} : listener;
	}

	/**
	 * Runs a trigger now, in the background, with {@code body} for {@code {{body}}}.
	 *
	 * @return the run id
	 */
	public String fire(Trigger t, String body) {
		try {
			this.onFire.accept(t);
		}
		catch (RuntimeException ex) {
			// a listener never stops a trigger
		}
		String text = fill(t.text() == null || t.text().isBlank() ? "{{body}}" : t.text(), body);
		AgentRunner.Request request = t.flow() != null && !t.flow().isBlank()
				? new AgentRunner.Request(null, t.flow(), null, text, List.of(), null, "trigger:" + t.name())
				: new AgentRunner.Request(t.agent(), null, null, text, List.of(), null, "trigger:" + t.name());
		String[] runId = { "" };
		java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
		this.workers.submit(() -> {
			AgentRunner.Result r = this.runner.run(request, e -> {
				if ("run.started".equals(e.type()) && e.data().get("runId") != null) {
					runId[0] = String.valueOf(e.data().get("runId"));
					started.countDown();
				}
			}, null);
			started.countDown();
			this.lastFired.put(t.name(), new Fired(t.name(), System.currentTimeMillis(), r.record().id(),
					r.record().status(), r.record().error()));
		});
		try {
			started.await(5, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		this.lastFired.put(t.name(), new Fired(t.name(), System.currentTimeMillis(), runId[0], "running", null));
		return runId[0];
	}

	static String fill(String template, String body) {
		ZonedDateTime now = ZonedDateTime.now();
		return template.replace("{{body}}", body == null ? "" : body)
			.replace("{{date}}", now.toLocalDate().toString())
			.replace("{{now}}", now.withNano(0).toLocalDateTime().toString());
	}

	private void tick() {
		try {
			ZonedDateTime now = ZonedDateTime.now();
			for (Trigger t : list()) {
				if (t.webhook() || t.bot() || !t.enabled()) {
					this.nextFire.remove(t.name());
					continue;
				}
				CronExpression cron;
				try {
					cron = CronExpression.parse(t.schedule().strip());
				}
				catch (RuntimeException ex) {
					continue;
				}
				ZonedDateTime next = this.nextFire.computeIfAbsent(t.name(), n -> cron.next(now));
				if (next != null && !next.isAfter(now)) {
					this.nextFire.put(t.name(), cron.next(now));
					fire(t, "");
				}
			}
		}
		catch (RuntimeException ex) {
			// the clock keeps going whatever one tick did
		}
	}

	private static String newToken() {
		byte[] b = new byte[18];
		new SecureRandom().nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.strip();
	}

	@Override
	public void close() {
		this.clock.shutdownNow();
		this.workers.shutdown();
	}

}
