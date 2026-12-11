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
			Boolean enabled, String token) {

		public Trigger {
			enabled = enabled == null || enabled;
		}

		public boolean webhook() {
			return this.schedule == null || this.schedule.isBlank();
		}

		public String target() {
			return this.flow != null && !this.flow.isBlank() ? "flow:" + this.flow : this.agent;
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
		if (!t.webhook()) {
			try {
				CronExpression.parse(t.schedule().strip());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("The schedule is not a valid cron (second minute hour day month weekday): "
						+ ex.getMessage());
			}
		}
		String token = t.token() == null || t.token().isBlank() ? newToken() : t.token();
		Trigger saved = new Trigger(t.name(), t.description(), blankToNull(t.agent()), blankToNull(t.flow()),
				blankToNull(t.schedule()), t.text(), t.enabled(), token);
		try {
			Files.writeString(this.dir.resolve(saved.name() + ".yaml"), YAML.writeValueAsString(saved), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.nextFire.remove(saved.name());
		return saved;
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
	}

	public Trigger parse(String text) {
		return YAML.readValue(text, Trigger.class);
	}

	public Optional<Fired> lastFired(String name) {
		return Optional.ofNullable(this.lastFired.get(name));
	}

	/** When a scheduled trigger fires next; empty for a webhook or a disabled one. */
	public Optional<ZonedDateTime> next(Trigger t) {
		if (t.webhook() || !t.enabled()) {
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
				if (t.webhook() || !t.enabled()) {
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
