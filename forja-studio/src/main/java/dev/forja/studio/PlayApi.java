package dev.forja.studio;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.model.OllamaModels;
import dev.forja.run.Eta;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpecStore;

/**
 * What the Playground shows while the person waits: how long a run usually takes on a model,
 * and whether that model still has to be loaded into memory.
 */
@RestController
public class PlayApi {

	private final RunStore runs;

	private final AgentSpecStore agents;

	private final OllamaModels models;

	public PlayApi(RunStore runs, AgentSpecStore agents, OllamaModels models) {
		this.runs = runs;
		this.agents = agents;
		this.models = models;
	}

	/**
	 * The forecast for a run of {@code name} (an agent, or a flow with {@code model=flow}) on
	 * {@code model} (the agent's chat model when left out): {@code p50Ms}, {@code p90Ms},
	 * {@code ttftP50Ms} and {@code runs} from its last good runs, or {@code runs: 0} with no
	 * forecast when there are too few. {@code loaded} says whether Ollama has the model in
	 * memory right now (always true for hosted models): if not, the first call loads it.
	 */
	@GetMapping("/forja/api/agents/{name}/eta")
	public Map<String, Object> eta(@PathVariable String name, @RequestParam(required = false) String model) {
		String m = model == null || model.isBlank()
				? this.agents.find(name).map(a -> a.models().chat()).orElse("") : model;
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("agent", name);
		out.put("model", m);
		Eta eta = m.isBlank() ? null : Eta.of(this.runs.recentCompleted(name, m, Eta.WINDOW)).orElse(null);
		out.put("runs", eta == null ? 0 : eta.runs());
		if (eta != null) {
			out.put("p50Ms", eta.p50Ms());
			out.put("p90Ms", eta.p90Ms());
			out.put("ttftP50Ms", eta.ttftP50Ms());
		}
		if (!m.isBlank() && !"flow".equals(m)) {
			out.put("loaded", this.models.isRemote(m) || this.models.loadedModels().contains(m));
		}
		return out;
	}

}
