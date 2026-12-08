// The track of a flow: its steps as stations in order, each with what it is doing right now,
// how long it has taken, and what it handed on. Times are run time (the t of each event), so a
// run followed again after leaving, or read back from history, shows the same numbers.
import { t as tr } from "./i18n.js";
import { h, icon, fmtMs } from "./ui.js";

/** Word by word difference of two texts: [[op, text]] with op "=", "-" or "+"; null if too long. */
export function wordDiff(a, b) {
	const x = a.split(/(\s+)/), y = b.split(/(\s+)/);
	if (x.length * y.length > 400000) return null;
	const m = x.length, n = y.length;
	const L = Array.from({ length: m + 1 }, () => new Uint16Array(n + 1));
	for (let i = m - 1; i >= 0; i--) for (let j = n - 1; j >= 0; j--) L[i][j] = x[i] === y[j] ? L[i + 1][j + 1] + 1 : Math.max(L[i + 1][j], L[i][j + 1]);
	const out = [];
	const push = (op, t) => { const last = out[out.length - 1]; if (last && last[0] === op) last[1] += t; else out.push([op, t]); };
	let i = 0, j = 0;
	while (i < m && j < n) {
		if (x[i] === y[j]) { push("=", x[i]); i++; j++; }
		else if (L[i + 1][j] >= L[i][j + 1]) push("-", x[i++]);
		else push("+", y[j++]);
	}
	while (i < m) push("-", x[i++]);
	while (j < n) push("+", y[j++]);
	return out;
}

const words = (t) => t.split(/\s+/).filter(Boolean).length;

export function createTrack(flow, agents) {
	const el = h("ol", { class: "track" });
	const st = new Map();
	let timer = null;
	let now = () => 0; // the run's clock right now, for the steps still going

	function build() {
		el.innerHTML = "";
		st.clear();
		flow.steps.forEach((s, i) => {
			const kind = s.type === "approve" ? "approve" : s.type === "parallel" ? "parallel" : "agent";
			const a = agents.find((x) => x.name === s.agent);
			const who = kind === "approve" ? tr("you approve") : kind === "parallel" ? (s.agents || []).join(" + ") : `${s.agent} · ${a?.models.chat || "?"}`;
			const pin = h("span", { class: "pin" }, kind === "approve" ? icon("approve") : String(i + 1));
			const time = h("span", { class: "time" });
			const state = h("div", { class: "state" }, "waiting");
			const out = h("div", { class: "out hidden" });
			const more = h("button", { class: "btn ghost sm more hidden", onclick: () => { out.classList.toggle("open"); more.textContent = tr(out.classList.contains("open") ? "Show less" : "Show all"); } }, "Show all");
			const feeds = kind !== "approve" ? h("div", { class: "feeds" }, h("span", {}, "receives"), ...(feedsOf(s, i).map((f) => h("code", {}, f)))) : null;
			const li = h("li", { class: "station" + (kind === "approve" ? " you" : "") },
				pin,
				h("div", { class: "card" },
					h("div", { class: "ttl" }, h("h3", {}, s.id), h("span", { class: "who" }, who), h("span", { class: "grow" }), time),
					state, kind === "approve" && s.question ? h("div", { class: "muted small", style: { marginTop: "6px" } }, s.question) : null,
					feeds, out, more));
			el.append(li);
			st.set(s.id, { li, pin, time, state, out, more, i, kind, t0: 0, text: "" });
		});
	}

	function feedsOf(s, i) {
		if (!s.input) return [i === 0 ? "{{input}}" : "{{previous}}"];
		return [...new Set((s.input.match(/\{\{\s*[\w-]+\s*\}\}/g) || []).map((m) => m.replace(/\s/g, "")))];
	}

	/**
	 * When a step reworks the text of the step before it (a reviewer, an editor), shows what it
	 * really changed, word by word: the model's own account of its edits is not to be trusted.
	 */
	function showChanges(x) {
		const before = [...st.values()].filter((p) => p.i < x.i && p.output).pop();
		if (!before || x.kind !== "agent") return;
		const diff = wordDiff(before.output.trim(), x.output.trim());
		if (!diff) return;
		const kept = diff.filter(([op]) => op === "=").reduce((n, [, t]) => n + words(t), 0);
		// an edit keeps most of the old text and adds little of its own; a writer working from
		// notes makes a new text, and a diff of the two would only be noise
		if (kept < words(before.output) * 0.6 || kept < words(x.output) * 0.85) return;
		const cut = diff.filter(([op]) => op === "-").reduce((n, [, t]) => n + words(t), 0);
		const added = diff.filter(([op]) => op === "+").reduce((n, [, t]) => n + words(t), 0);
		const head = h("div", { class: "changes-head" }, h("b", {}, tr(`changes against ${before.li.querySelector("h3").textContent}`)),
			cut || added ? h("span", {}, tr(`${cut} words cut · ${added} added`)) : h("span", {}, "no changes"));
		x.out.replaceChildren(head, h("div", { class: "diff" }, diff.map(([op, t]) => op === "=" ? t : h(op === "-" ? "del" : "ins", {}, t))));
		x.more.classList.toggle("hidden", x.output.length < 260);
	}

	function set(id, cls, label) {
		const x = st.get(id);
		if (!x) return null;
		x.li.classList.remove("hot", "done", "wait", "failed");
		if (cls) x.li.classList.add(cls);
		if (label !== undefined) x.state.textContent = tr(label);
		return x;
	}

	function tick() {
		for (const x of st.values()) if (x.li.classList.contains("hot") || x.li.classList.contains("wait")) x.time.textContent = fmtMs(Math.max(0, now() - x.t0));
	}

	return {
		el,
		reset() { build(); },
		/** Live runs tick on this clock; history leaves it alone. */
		clock(fn) { now = fn; if (!timer) timer = setInterval(tick, 200); },
		start(id, model, t = 0) {
			const x = set(id, "hot", "starting");
			if (!x) return;
			x.t0 = t;
			x.text = "";
			if (model) x.model = model;
			x.li.scrollIntoView({ block: "nearest", behavior: "smooth" });
		},
		model(id, model, warm) {
			const x = st.get(id);
			if (!x) return;
			x.text = ""; // each model call writes its own text: show the latest one
			x.state.textContent = warm ? tr(`${model} is thinking`) : tr(`loading ${model} into memory: with no GPU this takes a minute or two`);
		},
		text(id, delta) {
			const x = st.get(id);
			if (!x) return;
			x.text += delta;
			x.state.textContent = tr(`writing · ${x.text.length} characters`);
			x.out.classList.remove("hidden");
			x.out.textContent = x.text;
		},
		tool(id, name) { const x = st.get(id); if (x) x.state.textContent = tr(`using ${name}`); },
		done(id, output, t = 0) {
			const x = set(id, "done", "done");
			if (!x) return;
			x.pin.replaceChildren(icon("approve"));
			x.time.textContent = fmtMs(Math.max(0, t - x.t0));
			if (output) {
				x.output = output;
				x.out.textContent = output;
				x.out.classList.remove("hidden");
				x.more.classList.toggle("hidden", output.length < 260);
				showChanges(x);
			}
		},
		wait(id, t = 0) {
			const x = set(id, "wait", "waiting for you: answer in the chat");
			if (x) { x.t0 = t; x.li.scrollIntoView({ block: "nearest", behavior: "smooth" }); }
		},
		answered(id, approved, t = 0) {
			const x = set(id, approved ? "done" : "failed", approved ? "approved" : "stopped here");
			if (x) x.time.textContent = fmtMs(Math.max(0, t - x.t0));
		},
		/** A run that ended mid-way (history, or cancelled): steps still lit are not working any more. */
		settle() { for (const x of st.values()) if (x.li.classList.contains("hot") || x.li.classList.contains("wait")) set([...st.entries()].find(([, v]) => v === x)[0], null, "not finished"); },
		fail(id, error) { const x = set(id, "failed", "failed"); if (x && error) { x.out.textContent = tr(error); x.out.classList.remove("hidden"); } },
		stop() { clearInterval(timer); timer = null; },
	};
}
