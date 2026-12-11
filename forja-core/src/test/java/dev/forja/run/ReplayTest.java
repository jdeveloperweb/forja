package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

/** Rebuilding the conversation of a run up to one of its steps, from its trace alone. */
class ReplayTest {

	private final List<ForjaEvent> trace = new ArrayList<>();

	private int ev(String type, Object... kv) {
		Map<String, Object> data = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			data.put((String) kv[i], kv[i + 1]);
		}
		data.putIfAbsent("path", "");
		this.trace.add(new ForjaEvent(type, this.trace.size() * 10L, data));
		return this.trace.size() - 1;
	}

	private void started(String input) {
		ev("run.started", "agent", "a", "input", input, "images", 0, "history", Replay.FULL);
	}

	@Test
	void fromTheFirstModelCallOnlyTheUserMessage() {
		started("hi");
		int m = ev("model.started", "model", "m");
		ev("model.completed", "text", "hello", "toolCalls", List.of());
		Replay.Plan plan = Replay.plan("r", this.trace, m, List.of(), null);
		assertThat(plan.input()).isEqualTo("hi");
		assertThat(plan.history()).containsExactly(new Replay.Turn("user", "hi", List.of()));
		assertThat(plan.modelCalls()).isZero();
		assertThat(plan.tool()).isNull();
	}

	@Test
	void aLaterModelCallGetsEveryCallAndResultBeforeIt() {
		started("compare A and B");
		ev("model.started");
		ev("model.completed", "text", "Let me look.", "toolCalls", List.of("find", "find"));
		ev("tool.started", "name", "find", "arguments", "{\"q\":\"A\"}");
		ev("tool.completed", "name", "find", "result", "A is 1…", "full", "A is 1 and much more");
		ev("tool.started", "name", "find", "arguments", "{\"q\":\"B\"}");
		ev("tool.failed", "name", "find", "error", "timeout");
		int second = ev("model.started");
		ev("model.completed", "text", "A wins");

		Replay.Plan plan = Replay.plan("r", this.trace, second, List.of(), null);
		assertThat(plan.modelCalls()).isEqualTo(1);
		assertThat(plan.history()).hasSize(2);
		Replay.Turn said = plan.history().get(1);
		assertThat(said.text()).isEqualTo("Let me look.");
		assertThat(said.calls()).extracting(Replay.Call::arguments).containsExactly("{\"q\":\"A\"}", "{\"q\":\"B\"}");
		assertThat(said.calls()).extracting(Replay.Call::result)
			.as("the whole result, not the one cut for the trace; a failure as the error")
			.containsExactly("A is 1 and much more", "Error: timeout");
		assertThat(plan.reused()).hasSize(2);
	}

	@Test
	void aToolStepCanGetAnotherResultAndKeepsTheRestOfItsBatch() {
		started("compare A and B");
		ev("model.started");
		ev("model.completed", "text", "");
		int a = ev("tool.started", "name", "find", "arguments", "A");
		ev("tool.completed", "name", "find", "result", "A is 1");
		ev("tool.started", "name", "price", "arguments", "B");
		ev("tool.completed", "name", "price", "result", "B costs 2");
		ev("model.started");
		ev("model.completed", "text", "done");

		Replay.Plan edited = Replay.plan("r", this.trace, a, List.of(), "A is 100");
		assertThat(edited.tool()).isEqualTo("find");
		assertThat(edited.editedResult()).isEqualTo("A is 100");
		assertThat(edited.history().get(1).calls()).extracting(Replay.Call::result).containsExactly("A is 100", "B costs 2");
		assertThat(edited.modelCalls()).isEqualTo(1);

		Replay.Plan kept = Replay.plan("r", this.trace, a, List.of(), null);
		assertThat(kept.history().get(1).calls()).extracting(Replay.Call::result).containsExactly("A is 1", "B costs 2");
	}

	@Test
	void aStepAfterAMustUseRetryStartsFromTheRetryMessage() {
		started("write code");
		ev("model.started");
		ev("model.completed", "text", "here is code");
		ev("repair", "kind", "auto-run", "detail", "Forja ran it");
		ev("tool.started", "name", "runCode", "arguments", "{}", "auto", true);
		ev("tool.completed", "name", "runCode", "result", "Error: boom", "auto", true);
		ev("repair", "kind", "must-use", "detail", "asked again", "retry", "write code\n\n[Forja] fix it");
		ev("model.started");
		ev("model.completed", "text", "");
		int run = ev("tool.started", "name", "runCode", "arguments", "{\"code\":1}");
		ev("tool.completed", "name", "runCode", "result", "Returned: 1");
		int last = ev("model.started");

		Replay.Plan plan = Replay.plan("r", this.trace, last, List.of(), null);
		assertThat(plan.input()).isEqualTo("write code\n\n[Forja] fix it");
		assertThat(plan.history().get(0).text()).isEqualTo("write code\n\n[Forja] fix it");
		assertThat(plan.history()).hasSize(2);
		assertThat(plan.history().get(1).calls()).extracting(Replay.Call::name).containsExactly("runCode");
		assertThat(plan.reused()).extracting(Replay.Call::result).containsExactly("Returned: 1");

		// the run Forja made on its own is not a step of the agent
		assertThat(Replay.steps(this.trace)).extracting(Replay.Step::step).doesNotContain(4).contains(run);
		assertThatThrownBy(() -> Replay.plan("r", this.trace, 4, List.of(), null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void earlierTurnsOfTheSessionComeFirst() {
		started("and tomorrow?");
		int m = ev("model.started");
		List<Replay.Turn> earlier = List.of(new Replay.Turn("user", "weather today?", List.of()),
				new Replay.Turn("assistant", "sunny", List.of()));
		Replay.Plan plan = Replay.plan("r", this.trace, m, earlier, null);
		assertThat(plan.history()).extracting(Replay.Turn::text).containsExactly("weather today?", "sunny", "and tomorrow?");
		assertThat(plan.modelCalls()).isZero();
	}

	@Test
	void stepsOfATeammateAreNotStepsOfTheAgent() {
		started("ask the team");
		ev("model.started");
		ev("tool.started", "name", "writer", "arguments", "{}");
		int inner = ev("model.started", "path", "writer/");
		ev("tool.completed", "name", "writer", "result", "a post");
		assertThatThrownBy(() -> Replay.plan("r", this.trace, inner, List.of(), null))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Not a model or tool call");
		assertThat(Replay.steps(this.trace)).extracting(Replay.Step::kind).containsExactly("model", "tool");
	}

	@Test
	void saysWhyARunCannotBeReplayed() {
		RunStore.RunRecord record = new RunStore.RunRecord("r", "a", null, "m", "hi", "ok", "completed", 0, 0, 0, 0, 0, 0,
				0, 0, 0, 0, null, "studio");
		List<ForjaEvent> old = List.of(new ForjaEvent("run.started", 0, Map.of("agent", "a", "input", "hi", "images", 0)));
		assertThat(Replay.unavailable(new RunStore.RunWithTrace(record, old))).contains("recorded before");
		List<ForjaEvent> flow = List.of(new ForjaEvent("run.started", 0, Map.of("flow", "f", "input", "hi")));
		assertThat(Replay.unavailable(new RunStore.RunWithTrace(record, flow))).contains("flows");
		List<ForjaEvent> images = List.of(
				new ForjaEvent("run.started", 0, Map.of("agent", "a", "input", "hi", "images", 2, "history", Replay.FULL)));
		assertThat(Replay.unavailable(new RunStore.RunWithTrace(record, images))).contains("images");
		List<ForjaEvent> fine = List.of(
				new ForjaEvent("run.started", 0, Map.of("agent", "a", "input", "hi", "images", 0, "history", Replay.FULL)));
		assertThat(Replay.unavailable(new RunStore.RunWithTrace(record, fine))).isNull();
	}

	@Test
	void theRebuiltConversationTakesThePlaceOfTheFirstMessage() {
		List<Message> history = Replay.messages(List.of(new Replay.Turn("user", "hi", List.of()),
				new Replay.Turn("assistant", "", List.of(new Replay.Call("c1", "find", "{}", "found")))));
		assertThat(history).hasSize(3);
		assertThat(((AssistantMessage) history.get(1)).getToolCalls()).extracting(AssistantMessage.ToolCall::id)
			.containsExactly("c1");
		assertThat(((ToolResponseMessage) history.get(2)).getResponses().get(0).responseData()).isEqualTo("found");

		Prompt asked = new Prompt(List.of(new SystemMessage("be nice"), new UserMessage("hi"),
				new UserMessage("[note from the system] answer now")));
		Prompt sent = ReplayHistory.rewrite(asked, history, "hi");
		assertThat(sent.getInstructions()).extracting(Message::getText)
			.containsExactly("be nice", "hi", "", "", "[note from the system] answer now");

		// a retry message is not the replay's input: it stays, after the history
		Prompt retry = ReplayHistory.rewrite(new Prompt(List.of(new SystemMessage("s"), new UserMessage("hi\n\nfix it"))),
				history, "hi");
		assertThat(retry.getInstructions()).hasSize(5);
		assertThat(retry.getInstructions().get(4).getText()).isEqualTo("hi\n\nfix it");
	}

}
