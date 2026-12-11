// What a run is doing right now, in a few plain words, read from the events it streams.
// Kept apart from the DOM so the same reading serves the Playground, the comparison and tests.

/**
 * Follows one run: feed it every event with on(e); text is the phase in English (show it
 * through t()), key a stable name for styling. top is the agent the person talks to: events
 * from its teammates say who is working.
 */
export function createPhase(top) {
	let tries = 1; // 2 and up: the answer was refused and the agent is fixing it
	let key = "idle";
	let text = "";
	let waiting = false; // a person has to answer before the run goes on
	let cold = false; // the model is being loaded into memory
	const thinking = () => (tries > 1 ? `fixing (try ${tries})` : "thinking");
	const set = (k, s) => { key = k; text = s; };

	function on(e) {
		const d = (e && e.data) || {};
		const sub = top && d.agent && d.agent !== top;
		switch (e && e.type) {
			case "run.started": set("start", "getting ready"); break;
			case "route": set("route", "picking the model"); break;
			case "memory.recalled": set("recall", "remembering"); break;
			case "model.started":
				waiting = false;
				cold = d.warm === false;
				if (cold) set("load", "loading the model into memory");
				else if (sub) set("team", `${d.agent} is on it`);
				else set(tries > 1 ? "fix" : "think", thinking());
				break;
			case "text":
				cold = false;
				if (!sub && key !== "write") set("write", "writing the answer");
				break;
			case "reasoning":
				if (cold) { cold = false; set("think", thinking()); }
				break;
			case "model.completed":
				cold = false;
				if (key === "load") set("think", thinking());
				break;
			case "tool.started":
				if (String(d.block || "").startsWith("team:")) set("team", `asking ${d.block.slice(5)}`);
				else set("tool", `calling ${d.name}`);
				break;
			case "tool.completed":
			case "tool.failed":
				if (!waiting) set(tries > 1 ? "fix" : "think", thinking());
				break;
			case "repair":
				if (d.kind === "must-use" || d.kind === "schema") { tries++; set("fix", thinking()); }
				else if (d.kind === "auto-run") set("tool", "running the code it wrote");
				else set("fix", "fixing a tool call");
				break;
			case "model.escalated": tries = 1; set("escalate", `moving up to ${d.to}`); break;
			case "confirm.required":
			case "approve.required": waiting = true; set("wait", "waiting for your approval"); break;
			case "approve.answered": waiting = false; set("think", thinking()); break;
			case "step.started": set("step", `step ${d.step}`); break;
			case "run.completed": set("done", "done"); break;
			case "run.failed": set("failed", "failed"); break;
		}
		return { key, text };
	}

	return { on, get key() { return key; }, get text() { return text; }, get tries() { return tries; } };
}

/** How far along a run is against its usual time: 0..1, capped just short of the end while it runs. */
export function progress(elapsedMs, etaMs) {
	if (!etaMs || etaMs <= 0) return 0;
	return Math.min(0.97, Math.max(0, elapsedMs / etaMs));
}

/**
 * The best of a comparison, among the runs that passed: the fastest, and the cheapest when
 * their costs differ (all local models cost nothing). Each entry: { id, ok, ms, cost }.
 */
export function winners(results) {
	const passed = results.filter((r) => r.ok);
	const out = { fastest: null, cheapest: null, only: null };
	if (passed.length === 1) { out.only = passed[0].id; return out; }
	if (!passed.length) return out;
	out.fastest = passed.reduce((a, b) => (b.ms < a.ms ? b : a)).id;
	const costs = new Set(passed.map((r) => r.cost || 0));
	if (costs.size > 1) out.cheapest = passed.reduce((a, b) => ((b.cost || 0) < (a.cost || 0) ? b : a)).id;
	return out;
}
