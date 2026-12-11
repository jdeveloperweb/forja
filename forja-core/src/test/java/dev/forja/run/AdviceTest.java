package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.forja.spec.AgentSpec;

class AdviceTest {

	private static AgentSpec agent(String name, String model, List<String> tools, Double budget) {
		return new AgentSpec(name, null, new AgentSpec.Models(model, null, null, null, null), "x", "auto", tools, List.of(), null,
				null, null, null, new AgentSpec.Options(0.2, 4096, 8, List.of(), "text", null, budget, null));
	}

	private static Advice.AgentFacts facts(AgentSpec spec) {
		return new Advice.AgentFacts(spec, null, null, 2, 0, null, null, null, 100, 0, 5);
	}

	private static Map<String, Set<String>> installed() {
		Map<String, Set<String>> m = new LinkedHashMap<>();
		m.put("qwen2.5:0.5b", Set.of("completion", "tools"));
		m.put("gemma3:4b", Set.of("completion"));
		m.put("qwen2.5:7b", Set.of("completion", "tools"));
		return m;
	}

	private static Advice.Facts world(List<Advice.AgentFacts> agents, List<Advice.TriggerFacts> triggers) {
		return new Advice.Facts(true, installed(), Set.of(), agents, triggers);
	}

	@Test
	void aModelThatIsMissingOrCannotCallTools() {
		var missing = facts(agent("coder", "qwen3:14b", List.of("code"), null));
		var noTools = facts(agent("assistant", "gemma3:4b", List.of("tasks"), null));
		var fine = facts(agent("writer", "qwen2.5:7b", List.of(), null));
		var other = facts(agent("researcher", "qwen2.5:7b", List.of("web"), null));

		List<Advice.Item> out = Advice.of(world(List.of(missing, noTools, fine, other), List.of()));

		assertThat(out).extracting(Advice.Item::kind).containsExactly("model-missing", "no-tools");
		Advice.Item m = out.get(0);
		assertThat(m.severity()).isEqualTo("bad");
		assertThat(m.actions()).extracting(Advice.Action::label).containsExactly("Download qwen3:14b", "Switch to qwen2.5:7b");
		assertThat(m.actions().get(0).url()).isEqualTo("/forja/api/models/pull");
		assertThat(m.actions().get(0).confirm()).isNotBlank();
		// the most used model that calls tools, not the first one
		assertThat(out.get(1).actions().get(0).body()).containsEntry("model", "qwen2.5:7b");
		assertThat(out.get(1).actions().get(0).url()).isEqualTo("/forja/api/agents/assistant/model");
	}

	@Test
	void theCrivoPickWinsAndNothingWithoutOllama() {
		var a = new Advice.AgentFacts(agent("assistant", "qwen2.5:7b", List.of("tasks"), null), null, null, 4, 0,
				"qwen2.5:0.5b", 100, null, 100, 0, 3);
		List<Advice.Item> out = Advice.of(world(List.of(a), List.of()));
		assertThat(out).singleElement().satisfies(i -> {
			assertThat(i.kind()).isEqualTo("crivo-model");
			assertThat(i.severity()).isEqualTo("info");
			assertThat(i.actions().get(0).label()).isEqualTo("Switch to qwen2.5:0.5b");
		});

		var missing = facts(agent("coder", "qwen3:14b", List.of("code"), null));
		assertThat(Advice.of(new Advice.Facts(false, Map.of(), Set.of(), List.of(missing), List.of()))).isEmpty();
		assertThat(Advice.of(new Advice.Facts(true, installed(), Set.of("qwen3:14b"), List.of(missing), List.of())))
			.extracting(Advice.Item::kind)
			.containsExactly("model-pulling");
	}

	@Test
	void failingAgentsCasesBudgetAndWhatIsLive() {
		Health.AgentHealth h = new Health.AgentHealth("coder", 10, 4, 0.4, 1000, 2000, 0.5, 0, 0, List.of(), Map.of(), "fails often");
		var failing = new Advice.AgentFacts(agent("coder", "qwen2.5:7b", List.of("code"), null), h, "run-9", 3, 2, null, null, 2, 50,
				0, 6);
		var noCases = new Advice.AgentFacts(agent("writer", "qwen2.5:7b", List.of(), 10.0), null, null, 0, 0, null, null, null, null,
				9.5, 4);

		List<Advice.Item> out = Advice.of(world(List.of(failing, noCases), List.of()));

		assertThat(out).extracting(Advice.Item::kind).containsExactly("failing", "unchecked", "no-cases", "budget");
		Advice.Item f = out.get(0);
		assertThat(f.text()).isEqualTo("coder failed 4 of 10 runs in 7 days");
		assertThat(f.actions().get(0).run()).isEqualTo("run-9");
		assertThat(f.actions().get(1).href()).isEqualTo("#/crivo/coder?suggest=1");
		Advice.Item budget = out.get(3);
		assertThat(budget.severity()).isEqualTo("warn");
		assertThat(budget.text()).isEqualTo("writer spent US$ 9.50 of its US$ 10.00 monthly limit");
		assertThat(budget.actions().get(1).body()).containsEntry("monthlyBudgetUsd", 20.0);
		assertThat(out.get(2).actions().get(0).url()).isEqualTo("/forja/api/crivo/writer/cases/from-runs");
		assertThat(out.get(1).text()).isEqualTo("v2 of coder is live and passes 50% of the Crivo");
		assertThat(out.get(1).actions().get(0).href()).isEqualTo("#/crivo/coder?run=1");
	}

	@Test
	void aTriggerThatKeepsFailing() {
		List<Advice.TriggerFacts> triggers = List.of(new Advice.TriggerFacts("daily", "assistant", true, 3, "boom", "r1"),
				new Advice.TriggerFacts("once", "assistant", true, 1, "boom", "r2"),
				new Advice.TriggerFacts("paused", "assistant", false, 5, "boom", "r3"));
		List<Advice.Item> out = Advice.of(world(List.of(), triggers));
		assertThat(out).singleElement().satisfies(i -> {
			assertThat(i.text()).isEqualTo("The trigger daily failed 3 times in a row");
			assertThat(i.actions()).extracting(Advice.Action::label).containsExactly("See the error", "Pause");
			assertThat(i.actions().get(1).url()).isEqualTo("/forja/api/triggers/daily/enabled");
			assertThat(i.actions().get(1).body()).containsEntry("enabled", false);
		});
	}

}
