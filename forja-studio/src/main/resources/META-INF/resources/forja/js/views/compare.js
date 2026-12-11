// Comparing models in the Playground: the same question to 2 or 3 models, side by side.
// They run one after the other (Ollama answers one request at a time), so each time is honest.
import { t as tr } from "../i18n.js";
import { api, stream } from "../api.js";
import { h, icon, toast, fmtMs } from "../ui.js";
import { usd } from "../trace.js";
import { renderInto } from "../md.js";
import { createPhase, progress, winners } from "../phase.js";

const MAX = 3;

/**
 * The comparison board of one agent. models: [{ name, provider, own }] with its own model
 * first. makeTest(btn, question, tools) turns a question into a Crivo case.
 */
export function createCompare(spec, models, makeTest) {
	const storeKey = `forja.compare.${spec.name}`;
	const names = models.map((m) => m.name);
	let picked = (JSON.parse(localStorage.getItem(storeKey) || "null") || names.slice(0, 2)).filter((n) => names.includes(n)).slice(0, MAX);
	if (picked.length < 2) picked = names.slice(0, 2);
	const mustUse = spec.options?.mustUse || [];
	let current = null; // { controller, runId } of the run going now
	let stopped = false;
	let gone = false;

	// ---------- which models ----------
	const pick = h("div", { class: "pgx-pick" });
	function drawPick() {
		pick.replaceChildren(icon("metrics"), h("span", {}, "Models side by side"),
			...models.map((m) => {
				const on = picked.includes(m.name);
				const box = h("input", { type: "checkbox", checked: on, disabled: !on && picked.length >= MAX });
				box.addEventListener("change", () => {
					picked = box.checked ? [...picked, m.name] : picked.filter((n) => n !== m.name);
					picked = names.filter((n) => picked.includes(n)); // keep the list order
					localStorage.setItem(storeKey, JSON.stringify(picked));
					drawPick();
				});
				return h("label", { class: "pgx-model" + (on ? " on" : "") }, box, h("span", {}, m.name),
					m.own ? h("small", {}, "its own") : m.provider ? h("small", {}, "paid") : null);
			}),
			h("small", { class: "pgx-hint" }, "pick 2 or 3 · they run one after the other"));
	}
	drawPick();

	// ---------- the board ----------
	const board = h("div", { class: "pgx-board" },
		h("div", { class: "welcome" }, h("h3", {}, "Compare models"),
			h("div", {}, "Ask one question: each model answers it in its own column, one after the other, with its time, tokens, cost and tools.")));

	/** One model's column in a round. */
	function column(model, paid) {
		const phase = createPhase(spec.name);
		const state = h("span", { class: "pgx-state" }, "queued");
		const clock = h("span", { class: "pgx-clock" });
		const fill = h("i");
		const bar = h("div", { class: "pgx-bar" }, fill);
		const answer = h("div", { class: "pgx-ans md" });
		const stats = h("div", { class: "pgx-stats" });
		const badges = h("div", { class: "pgx-badges" });
		const el = h("div", { class: "pgx-col pgx-s-queued" },
			h("div", { class: "pgx-col-head" }, h("b", { title: model }, model), paid ? h("small", {}, "paid") : null, state),
			h("div", { class: "pgx-time" }, clock, bar), badges, answer, stats);
		const tools = new Map(); // name -> passed
		let draft = "";
		let started = 0;
		let eta = 0;
		let result = null; // { ok, ms, cost, data }
		const setState = (cls, text) => {
			el.classList.remove("pgx-s-queued", "pgx-s-running", "pgx-s-done", "pgx-s-failed");
			el.classList.add("pgx-s-" + cls);
			state.textContent = tr(text);
		};
		const col = {
			model, el, tools, get result() { return result; }, get running() { return started && !result; },
			setEta(ms) {
				eta = ms || 0;
				if (!started && eta) clock.textContent = tr(`usually takes ~${fmtMs(eta)}`);
			},
			start() { started = Date.now(); setState("running", "getting ready"); answer.textContent = ""; },
			tick() {
				if (!started || result) return;
				const ms = Date.now() - started;
				clock.textContent = eta ? tr(`${fmtMs(ms)} of ~${fmtMs(eta)}`) : fmtMs(ms);
				fill.style.width = (progress(ms, eta) * 100).toFixed(1) + "%";
				el.classList.toggle("pgx-late", !!eta && ms > eta * 1.5);
			},
			on(e) {
				const d = e.data || {};
				const p = phase.on(e);
				if (!result && p.text && e.type !== "run.completed" && e.type !== "run.failed") state.textContent = tr(p.text);
				const sub = d.agent && d.agent !== spec.name;
				switch (e.type) {
					case "model.started": if (!sub) draft = ""; break;
					case "text": if (!sub) { draft += d.delta || ""; renderInto(answer, draft); } break;
					case "tool.started": if (!tools.has(d.name)) tools.set(d.name, null); break;
					case "tool.completed": tools.set(d.name, d.ok !== false); break;
					case "tool.failed": tools.set(d.name, false); break;
					case "run.completed":
					case "run.failed": finish(e.type === "run.completed", d); break;
				}
			},
			fail(message) {
				if (result) return;
				result = { ok: false, ms: started ? Date.now() - started : 0, cost: 0, data: null };
				setState("failed", started ? "failed" : "stopped");
				answer.classList.add("failed");
				answer.textContent = message;
				clock.textContent = started ? fmtMs(result.ms) : "";
			},
			badge(kind, text) { el.classList.add("pgx-win"); badges.append(h("span", { class: "pgx-badge " + kind }, text)); },
		};
		function finish(ok, d) {
			result = { ok, ms: d.durationMs || Date.now() - started, cost: d.costUsd || 0, data: d };
			setState(ok ? "done" : "failed", ok ? "passed" : "failed");
			clock.textContent = fmtMs(result.ms);
			fill.style.width = "100%";
			if (ok) renderInto(answer, d.output || draft || tr("(no answer)"));
			else { answer.classList.add("failed"); answer.textContent = d.error ? tr(d.error) : tr("The run failed."); }
			const tokens = (d.promptTokens || 0) + (d.completionTokens || 0);
			const toolChips = [...tools].map(([n, passed]) => h("span", { class: "pgx-tool" + (passed === false ? " bad" : "") }, n));
			const fixes = d.repairs || 0;
			stats.replaceChildren(...[
				stat("time", fmtMs(result.ms)),
				stat("tokens", String(tokens)),
				stat("cost", d.costUsd ? usd(d.costUsd) : tr("free")),
				stat("tools", toolChips.length ? toolChips : h("span", { class: "muted" }, "none")),
				mustUse.length ? stat("required tool", ok ? h("span", { class: "pgx-ok" }, tr(`✓ ${mustUse.join(" or ")} passed`))
					: h("span", { class: "pgx-bad" }, tr(`✗ ${mustUse.join(" or ")} did not pass`))) : null,
				stat("fixes", fixes ? h("span", { class: "pgx-warn" }, String(fixes)) : "0")].filter(Boolean));
		}
		return col;
	}
	const stat = (label, value) => h("div", { class: "pgx-stat" }, h("small", {}, label), h("span", {}, value));

	/** Asks every picked model the same question, one after the other. */
	async function ask(text) {
		if (picked.length < 2) { toast(tr("Pick 2 or 3 models to compare"), true); return; }
		stopped = false;
		board.querySelector(".welcome")?.remove();
		const cols = picked.map((m) => column(m, !!models.find((x) => x.name === m)?.provider));
		let active = 0;
		let follow = true; // on a phone the tab follows the model running, until the person picks one
		const tabs = h("div", { class: "pgx-tabs" });
		const show = (i) => {
			active = i;
			cols.forEach((c, k) => c.el.classList.toggle("on", k === i));
			[...tabs.children].forEach((b, k) => b.classList.toggle("on", k === i));
		};
		cols.forEach((c, i) => tabs.append(h("button", { class: "pgx-tab", onclick: () => { follow = false; show(i); } }, h("i"), c.model)));
		const syncTabs = () => cols.forEach((c, i) => { tabs.children[i].className = "pgx-tab" + (i === active ? " on" : "") + " pgx-s-" + (c.result ? (c.result.ok ? "done" : "failed") : c.running ? "running" : "queued"); });
		const foot = h("div", { class: "pgx-foot" });
		const round = h("section", { class: "pgx-round" },
			h("div", { class: "msg you" }, text), tabs,
			h("div", { class: "pgx-cols", style: { "--n": String(cols.length) } }, cols.map((c) => c.el)), foot);
		board.append(round);
		show(0);
		syncTabs();
		round.scrollIntoView({ behavior: "smooth", block: "start" });

		// what each model usually takes for this agent
		cols.forEach((c) => api.get(`/agents/${encodeURIComponent(spec.name)}/eta?model=${encodeURIComponent(c.model)}`)
			.then((r) => { if (r.runs) c.setEta(r.p50Ms); }).catch(() => null));
		const tick = setInterval(() => { cols.forEach((c) => c.tick()); syncTabs(); }, 250);
		try {
			for (let i = 0; i < cols.length; i++) {
				const c = cols[i];
				if (stopped || gone) { c.fail(tr("Stopped before its turn.")); continue; }
				if (follow) show(i);
				const controller = new AbortController();
				current = { controller, runId: null };
				c.start();
				syncTabs();
				try {
					await stream("/run", { agent: spec.name, text, model: c.model },
						(e) => { if (e.type === "run.started") current.runId = e.data?.runId; if (!gone) c.on(e); }, controller.signal);
					if (!c.result) c.fail(tr("The stream ended before the run finished."));
				}
				catch (err) { c.fail(err.name === "AbortError" ? tr("Stopped.") : err.message); }
				syncTabs();
			}
		}
		finally {
			clearInterval(tick);
			current = null;
			syncTabs();
		}
		if (gone) return;
		// the best of the round
		const w = winners(cols.map((c, i) => ({ id: i, ok: !!c.result?.ok, ms: c.result?.ms || 0, cost: c.result?.cost || 0 })));
		if (w.only !== null) cols[w.only].badge("only", tr("the only one that passed"));
		if (w.fastest !== null) cols[w.fastest].badge("fast", tr("fastest"));
		if (w.cheapest !== null) cols[w.cheapest].badge("cheap", tr("cheapest"));
		const best = w.fastest ?? w.only;
		const lead = best !== null ? cols[best] : null;
		foot.replaceChildren(...[
			h("span", { class: "pgx-sum" }, lead ? tr(`fastest that passed: ${lead.model} · ${fmtMs(lead.result.ms)}`) : tr("None passed.")),
			lead ? h("button", { class: "btn ghost sm", title: "Save this question as a Crivo case: it checks the same tools are used, in the same language, every time",
				onclick: (ev) => makeTest(ev.currentTarget, text, [...lead.tools.keys()]) }, icon("crivo"), "Make it a test") : null].filter(Boolean));
		if (follow && best !== null) show(best);
	}

	async function cancel() {
		stopped = true;
		if (current?.runId) await api.post(`/runs/${current.runId}/cancel`).catch(() => null);
		current?.controller.abort();
	}

	return { pick, board, ask, cancel, leave() { gone = true; stopped = true; current?.controller.abort(); } };
}
