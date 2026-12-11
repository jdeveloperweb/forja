package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.context.support.StaticApplicationContext;

import dev.forja.config.ForjaDatabase;
import dev.forja.flow.Approvals;
import dev.forja.flow.FlowStore;
import dev.forja.knowledge.KnowledgeStore;
import dev.forja.mcp.McpConnections;
import dev.forja.memory.MemoryStore;
import dev.forja.model.OllamaModels;
import dev.forja.reliability.Confirmations;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.ToolCatalog;

/**
 * A run done again from a step, end to end: a scripted model stands in for Ollama, so the
 * test sees exactly what the model is handed and which tools really run.
 */
class ReplayRunTest {

	@TempDir
	Path dir;

	final FakeModels models = new FakeModels();

	final Weather weather = new Weather();

	RunStore runs;

	Confirmations confirmations = new Confirmations();

	static class FakeModels extends OllamaModels {

		final Map<String, ScriptedChatModel> byName = new ConcurrentHashMap<>();

		FakeModels() {
			super("http://127.0.0.1:1", "5m");
		}

		ScriptedChatModel model(String name) {
			return this.byName.computeIfAbsent(name, n -> new ScriptedChatModel());
		}

		@Override
		public ChatModel chat(String model, double temperature, int contextWindow) {
			return model(model);
		}

		@Override
		public boolean supportsTools(String model) {
			return true;
		}

		@Override
		public Set<String> loadedModels() {
			return Set.of();
		}

		@Override
		public EmbeddingModel embeddingIfInstalled(String model) {
			return null;
		}

	}

	public static class Weather {

		final AtomicInteger calls = new AtomicInteger();

		final AtomicInteger sent = new AtomicInteger();

		@Tool(description = "Weather in a city")
		public String weather(String city) {
			this.calls.incrementAndGet();
			return "Returned: Sunny in " + city;
		}

		@Tool(description = "Sends a message")
		public String send(String text) {
			this.sent.incrementAndGet();
			return "sent";
		}

	}

	AgentRunner runner(String extra) throws Exception {
		Path agents = Files.createDirectories(this.dir.resolve("agents"));
		Files.writeString(agents.resolve("w.yaml"), """
				name: w
				models:
				  chat: small
				instructions: You tell the weather.
				tools: [weather]
				memory:
				  longTerm: false
				""" + extra);
		StaticApplicationContext ctx = new StaticApplicationContext();
		ctx.refresh();
		ToolCatalog catalog = new ToolCatalog(ctx);
		catalog.register("weather", "Weather", this.weather);
		ForjaDatabase db = new ForjaDatabase(this.dir.resolve("data"));
		this.runs = new RunStore(db.jdbc());
		return new AgentRunner(new AgentSpecStore(agents), new FlowStore(this.dir.resolve("flows")), this.models,
				catalog, new McpConnections(), new MemoryStore(db.jdbc()), new KnowledgeStore(db.jdbc()), this.runs,
				this.confirmations, new Approvals(),
				DefaultSessionService.builder().sessionRepository(InMemorySessionRepository.builder().build()).build(),
				ZoneId.of("UTC"));
	}

	private static int index(List<ForjaEvent> trace, String type, int nth) {
		int seen = 0;
		for (int i = 0; i < trace.size(); i++) {
			if (trace.get(i).type().equals(type) && seen++ == nth) {
				return i;
			}
		}
		throw new AssertionError("no " + type + " #" + nth);
	}

	private static String toolResults(Prompt prompt) {
		StringBuilder out = new StringBuilder();
		for (Message m : prompt.getInstructions()) {
			if (m instanceof ToolResponseMessage t) {
				t.getResponses().forEach(r -> out.append(r.name()).append('=').append(r.responseData()).append(';'));
			}
		}
		return out.toString();
	}

	@Test
	void editedToolResultGoesToTheOtherModelAndNoToolRunsAgain() throws Exception {
		AgentRunner runner = runner("");
		this.models.model("small").replyWithToolCall("weather", "{\"city\":\"Rio\"}").reply("It is sunny in Rio.");
		AgentRunner.Result original = runner.run(AgentRunner.Request.agent("w", null, "Weather in Rio?", List.of(), "studio"),
				null, null);
		assertThat(original.completed()).isTrue();
		assertThat(this.weather.calls).hasValue(1);

		RunStore.RunWithTrace saved = this.runs.get(original.record().id());
		assertThat(Replay.unavailable(saved)).isNull();
		List<Replay.Step> steps = Replay.steps(saved.trace());
		assertThat(steps).extracting(Replay.Step::kind).containsExactly("model", "tool", "model");
		assertThat(steps.get(1).result()).isEqualTo("\"Returned: Sunny in Rio\"");

		int toolStep = steps.get(1).step();
		Replay.Plan plan = Replay.plan(saved.run().id(), saved.trace(), toolStep, List.of(), "Returned: Snowing in Rio");
		this.models.model("big").reply("Snow in Rio, take a coat.");
		AgentRunner.Result replay = runner.replay(
				new AgentRunner.Request("w", null, null, "Weather in Rio?", List.of(), "big", "studio"), plan,
				"You tell the weather, briefly.", null, null);

		assertThat(replay.completed()).isTrue();
		assertThat(replay.output()).isEqualTo("Snow in Rio, take a coat.");
		assertThat(this.weather.calls).as("reused results never run the tool again").hasValue(1);
		Prompt seen = this.models.model("big").lastPrompt();
		assertThat(toolResults(seen)).isEqualTo("weather=Returned: Snowing in Rio;");
		assertThat(seen.getInstructions().get(0).getText()).startsWith("You tell the weather, briefly.");
		assertThat(seen.getInstructions()).hasSize(4); // system, user, assistant with the call, tool result
		assertThat(seen.getInstructions().get(1).getText()).isEqualTo("Weather in Rio?");

		Map<String, Object> started = replay.trace().get(0).data();
		assertThat(started).containsEntry("replayOf", saved.run().id()).containsEntry("replayStep", toolStep);
		assertThat(this.runs.replayOf(replay.record().id())).get()
			.satisfies(l -> {
				assertThat(l.replayOf()).isEqualTo(saved.run().id());
				assertThat(l.changes()).containsEntry("model", "big").containsEntry("tool", "weather")
					.containsEntry("instructions", true);
			});
		assertThat(this.runs.replaysOf(saved.run().id())).hasSize(1);

		// the replay can itself be done again: its conversation starts from what it was handed
		RunStore.RunWithTrace again = this.runs.get(replay.record().id());
		assertThat(Replay.unavailable(again)).isNull();
		int answer = Replay.steps(again.trace()).get(0).step();
		Replay.Plan second = Replay.plan(again.run().id(), again.trace(), answer, List.of(), null);
		assertThat(second.history()).hasSize(2);
		assertThat(second.history().get(1).calls().get(0).result()).isEqualTo("Returned: Snowing in Rio");
	}

	@Test
	void fromAModelStepTheModelIsAskedAgainWithTheRecordedResults() throws Exception {
		AgentRunner runner = runner("");
		this.models.model("small").replyWithToolCall("weather", "{\"city\":\"Rio\"}").reply("Sunny.");
		AgentRunner.Result original = runner.run(AgentRunner.Request.agent("w", null, "Weather in Rio?", List.of(), "studio"),
				null, null);
		RunStore.RunWithTrace saved = this.runs.get(original.record().id());
		int secondCall = index(saved.trace(), "model.started", 1);
		Replay.Plan plan = Replay.plan(saved.run().id(), saved.trace(), secondCall, List.of(), null);
		assertThat(plan.modelCalls()).isEqualTo(1);
		this.models.model("small").reply("Sunny again.");
		AgentRunner.Result replay = runner.replay(AgentRunner.Request.agent("w", null, "Weather in Rio?", List.of(), "studio"),
				plan, null, null, null);
		assertThat(replay.output()).isEqualTo("Sunny again.");
		assertThat(toolResults(this.models.model("small").lastPrompt())).isEqualTo("weather=\"Returned: Sunny in Rio\";");
		assertThat(this.weather.calls).hasValue(1);
	}

	@Test
	void aReusedPassingCallCountsForMustUse() throws Exception {
		AgentRunner runner = runner("""
				options:
				  mustUse: [weather]
				""");
		this.models.model("small").replyWithToolCall("weather", "{\"city\":\"Rio\"}").reply("Sunny.");
		AgentRunner.Result original = runner.run(AgentRunner.Request.agent("w", null, "Weather in Rio?", List.of(), "studio"),
				null, null);
		assertThat(original.completed()).isTrue();
		RunStore.RunWithTrace saved = this.runs.get(original.record().id());
		int secondCall = index(saved.trace(), "model.started", 1);
		Replay.Plan plan = Replay.plan(saved.run().id(), saved.trace(), secondCall, List.of(), null);
		this.models.model("other").reply("Sunny, from another model.");
		AgentRunner.Result replay = runner.replay(
				new AgentRunner.Request("w", null, null, "Weather in Rio?", List.of(), "other", "studio"), plan, null, null,
				null);
		assertThat(replay.completed()).as("the reused weather call passed, so the answer counts").isTrue();
		assertThat(replay.trace()).noneMatch(e -> e.type().equals("repair"));
		assertThat(Replay.mustUsePassed(this.runs.get(replay.record().id()).trace(), List.of("weather"))).isTrue();

		// a failing result typed by hand does not count: the agent is asked to call it again
		int toolStep = index(saved.trace(), "tool.started", 0);
		Replay.Plan failing = Replay.plan(saved.run().id(), saved.trace(), toolStep, List.of(), "Error: the service is down");
		this.models.model("other").reply("Sunny anyway.").replyWithToolCall("weather", "{\"city\":\"Rio\"}").reply("Sunny.");
		AgentRunner.Result fixed = runner.replay(
				new AgentRunner.Request("w", null, null, "Weather in Rio?", List.of(), "other", "studio"), failing, null,
				null, null);
		assertThat(fixed.trace()).anyMatch(e -> e.type().equals("repair") && "must-use".equals(e.data().get("kind")));
		assertThat(this.weather.calls).as("only the new call ran").hasValue(2);
	}

	@Test
	void aToolThatNeedsApprovalIsNotExecutedByAReplay() throws Exception {
		AgentRunner runner = runner("confirm: [send]\n");
		this.models.model("small").replyWithToolCall("send", "{\"text\":\"hi\"}").reply("I will send it once you approve.");
		AgentRunner.Result original = runner.run(AgentRunner.Request.agent("w", null, "Send hi", List.of(), "studio"),
				null, null);
		assertThat(this.weather.sent).hasValue(0);
		RunStore.RunWithTrace saved = this.runs.get(original.record().id());
		assertThat(saved.trace()).anyMatch(e -> e.type().equals("confirm.required"));
		int toolStep = index(saved.trace(), "tool.started", 0);
		Replay.Plan plan = Replay.plan(saved.run().id(), saved.trace(), toolStep, List.of(), null);
		assertThat(plan.history().get(1).calls().get(0).result()).contains("NOT EXECUTED YET");

		this.models.model("small").replyWithToolCall("send", "{\"text\":\"hi\"}").reply("Waiting for approval.");
		int pending = this.confirmations.list().size();
		runner.replay(AgentRunner.Request.agent("w", null, "Send hi", List.of(), "studio"), plan, null, null, null);
		assertThat(this.weather.sent).as("a new call still waits for a human").hasValue(0);
		assertThat(this.confirmations.list()).hasSize(pending + 1);
	}

}
