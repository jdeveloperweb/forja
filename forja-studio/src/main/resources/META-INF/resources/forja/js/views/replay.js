// Doing a run again from one of its steps: pick a model or tool call of a past run, change the
// model, the instructions or what the tool returned, and see both runs side by side from there.
import { t as tr } from "../i18n.js";
import { api, stream } from "../api.js";
import { h, icon, toast, fmtMs, modal, COLORS } from "../ui.js";
import { store } from "../app.js";
import { renderTrace } from "../trace.js";
import { markdown } from "../md.js";

const enc = encodeURIComponent;

function short(s, n) {
	s = String(s ?? "");
	return s.length > n ? s.slice(0, n) + "…" : s;
}

/** Tool results come as a JSON string ("\"Returned: …\""): the text itself reads and edits better. */
function plain(result) {
	const r = String(result ?? "");
	if (r.length > 1 && r.startsWith('"') && r.endsWith('"')) {
		try { const v = JSON.parse(r); if (typeof v === "string") return v; } catch { /* not a JSON string */ }
	}
	return r;
}

function stepLabel(s) {
	if (!s) return "";
	return s.kind === "model" ? tr(`model call #${s.call} · ${s.name}`) : s.name;
}

function changeChips(changes) {
	const c = changes || {};
	const chips = [];
	if (c.model) chips.push(h("span", { class: "chip" }, h("i", { style: { "--k": COLORS.model } }), tr(`model: ${c.model}`)));
	if (c.instructions) chips.push(h("span", { class: "chip" }, h("i", { style: { "--k": COLORS.agent } }), "instructions edited"));
	if (c.toolResult !== undefined) chips.push(h("span", { class: "chip" }, h("i", { style: { "--k": COLORS.tools } }), tr(`${c.tool} result edited`)));
	if (!chips.length) chips.push(h("span", { class: "chip" }, "nothing changed: same model, same instructions"));
	return h("div", { class: "chips" }, chips);
}

/**
 * The part of a run's x-ray about replays: the button to do it again from a step (or why it
 * cannot be), where it came from when it is a replay, and the replays made of it.
 */
export function replayBox(runId, openRun) {
	const box = h("div", { class: "rp-box" }, h("div", { class: "muted small" }, "…"));
	// one window at a time: the x-ray closes when the replay or the comparison opens
	const leave = () => box.closest(".modal-bg")?.remove();
	api.get(`/runs/${enc(runId)}/replay`).then((info) => {
		const parts = [];
		if (info.replayOf) {
			parts.push(h("div", { class: "rp-origin" }, icon("route"),
				h("span", {}, tr(`Done again from step ${info.replayOf.number} of another run`)),
				h("button", { class: "btn sm", onclick: () => { leave(); compareView(runId, openRun); } }, "Compare with the original")));
		}
		const start = h("button", { class: "btn sm hot", disabled: info.available ? null : "disabled", onclick: () => { leave(); replayView(runId, info, openRun); } },
			icon("play"), "Redo from a step");
		parts.push(h("div", { class: "rp-start" }, start,
			info.available ? h("small", { class: "muted" }, "Pick a model or tool call and go on from there with another model, other instructions or another tool result. Nothing before that step runs again.")
				: h("small", { class: "rp-why" }, tr(info.reason))));
		if (info.replays.length) {
			parts.push(h("div", { class: "rp-list" },
				h("div", { class: "eyebrow" }, tr(`Done again ${info.replays.length}×`)),
				info.replays.map((r) => h("div", { class: "rp-item" },
					h("span", { class: "rp-st " + (r.status === "completed" ? "ok" : "bad") }, r.status === "completed" ? "completed" : "failed"),
					h("span", { class: "small" }, tr(`from step ${r.number}`)), changeChips(r.changes),
					h("span", { class: "small muted" }, fmtMs(r.durationMs)),
					h("button", { class: "btn sm", onclick: () => { leave(); compareView(r.runId, openRun); } }, "Compare")))));
		}
		box.replaceChildren(...parts);
	}).catch((e) => box.replaceChildren(h("small", { class: "muted" }, tr(e.message))));
	return box;
}

/** Picking the step and what to change, then running it. */
function replayView(runId, info, openRun) {
	const steps = info.steps;
	let chosen = steps.find((s) => s.kind === "tool") || steps[0];
	let model = "", instructions = info.instructions || "", toolResult = null;

	const models = (store.overview?.models || []).filter((m) => !m.name.includes("embed") && (m.capabilities || []).includes("completion"));
	const body = h("div", { class: "rp" });
	const close = modal(body);

	const list = h("div", { class: "rp-steps", role: "listbox" });
	const form = h("div", { class: "rp-form" });

	function drawSteps() {
		list.replaceChildren(...steps.map((s, i) => h("button", {
			class: "rp-step" + (s === chosen ? " on" : ""), role: "option", "aria-selected": s === chosen ? "true" : "false",
			onclick: () => { chosen = s; toolResult = null; drawSteps(); drawForm(); },
		},
		h("span", { class: "rp-n" }, String(i + 1)),
		h("span", { class: "rp-k", style: { color: s.kind === "model" ? COLORS.model : COLORS.tools } }, icon(s.kind === "model" ? "model" : "tools")),
		h("span", { class: "rp-what" },
			h("b", {}, stepLabel(s)),
			s.kind === "tool" ? h("small", { class: "mono" }, short(s.arguments, 120)) : null,
			s.kind === "tool" && s.result != null ? h("small", { class: "rp-res" + (s.ok === false ? " bad" : "") }, "→ " + short(plain(s.result), 160)) : null))));
	}

	function drawForm() {
		const isTool = chosen?.kind === "tool";
		form.replaceChildren(
			h("div", { class: "eyebrow" }, tr(`from step ${steps.indexOf(chosen) + 1}: ${stepLabel(chosen)}`)),
			h("p", { class: "small muted" }, isTool
				? "Everything before this call is handed to the model as it was recorded. This tool's result goes to the model (edit it to ask: what if it had returned this?), and the model goes on from there."
				: "Everything before this call is handed to the model as it was recorded, and this model call is made again."),
			h("label", { class: "field" }, h("span", {}, "Model"),
				h("select", { class: "input", onchange: (e) => { model = e.target.value; } },
					h("option", { value: "" }, tr(`same model · ${info.model || "—"}`)),
					models.filter((m) => m.name !== info.model).map((m) => h("option", { value: m.name, selected: m.name === model ? "selected" : null }, m.name + (m.provider ? tr(" · paid") : ""))))),
			isTool ? h("label", { class: "field" }, h("span", {}, tr(`What ${chosen.name} returned`)),
				h("textarea", { class: "input mono rp-ta", rows: 5, oninput: (e) => { toolResult = e.target.value; } }, toolResult ?? plain(chosen.result)),
				h("small", { class: "muted" }, "Typed by hand, nothing runs: not even a tool that needs approval.")) : null,
			h("details", { class: "rp-ins" }, h("summary", { class: "small" }, "Instructions (the draft, as the Studio uses)"),
				h("textarea", { class: "input rp-ta", rows: 7, oninput: (e) => { instructions = e.target.value; } }, instructions)),
			h("div", { class: "rp-go" },
				h("button", { class: "btn primary", onclick: go }, icon("play"), "Redo from here"),
				h("small", { class: "muted" }, "A new run, with its own x-ray; the original stays as it is.")));
	}

	async function go() {
		const payload = { step: chosen.step };
		if (model) payload.model = model;
		if (instructions.trim() && instructions.trim() !== (info.instructions || "").trim()) payload.instructions = instructions;
		if (chosen.kind === "tool" && toolResult !== null && toolResult !== plain(chosen.result)) payload.toolResult = toolResult;
		const status = h("div", { class: "rp-status" }, h("span", { class: "rp-spin" }), h("span", {}, "Redoing…"));
		const said = h("div", { class: "rp-said" });
		let newId = null, moves = 0;
		const cancel = h("button", { class: "btn sm", onclick: () => newId && api.post(`/runs/${enc(newId)}/cancel`).catch(() => null) }, icon("stop"), "Stop");
		body.replaceChildren(h("div", { class: "eyebrow" }, "Redo from a step"), h("h2", {}, info.agent), changeChips({ ...(payload.model ? { model } : {}), ...(payload.instructions ? { instructions: true } : {}), ...(payload.toolResult !== undefined ? { tool: chosen.name, toolResult: true } : {}) }),
			h("div", { class: "rp-live" }, status, cancel), said);
		let end = null;
		try {
			await stream(`/runs/${enc(runId)}/replay`, payload, (e) => {
				moves++;
				if (e.type === "run.started") newId = e.data.runId;
				if (e.type === "text") said.append(e.data.delta);
				if (e.type === "tool.started") status.lastChild.textContent = tr(`Redoing… ${e.data.name}`);
				else if (e.type === "model.started") status.lastChild.textContent = tr(`Redoing… ${e.data.model}`);
				if (e.type === "run.completed" || e.type === "run.failed") end = e;
			});
		}
		catch (e) {
			toast(tr(e.message), true);
		}
		if (!newId) { close(); return; }
		if (!end) toast("The stream ended before the run did: open it from the history.", true);
		close();
		compareView(newId, openRun);
	}

	body.append(
		h("div", { class: "eyebrow" }, "Redo from a step"),
		h("h2", {}, info.agent),
		h("p", { class: "small muted" }, "Pick where to start again. The conversation up to there is rebuilt from what was recorded: the user's message, the model's calls and the tools' results. No tool runs again."),
		h("div", { class: "rp-pick" }, list, form));
	drawSteps();
	drawForm();
}

const ROWS = [
	["ms", "time from the step", (v) => fmtMs(v), true],
	["completionTokens", "tokens written", String, true],
	["promptTokens", "tokens read", String, true],
	["modelCalls", "model calls", String, true],
	["repairs", "repairs", String, true],
];

function delta(key, a, b, fmt) {
	const d = b[key] - a[key];
	if (!d) return h("small", { class: "rp-d" }, "=");
	const better = d < 0;
	const txt = (d > 0 ? "+" : "−") + fmt(Math.abs(d));
	return h("small", { class: "rp-d " + (better ? "better" : "worse") }, txt);
}

function mustUseText(v) {
	return v === true ? "passed" : v === false ? "did not pass" : "—";
}

/** The original and the replay, side by side from the step on. */
export async function compareView(replayId, openRun) {
	let c;
	try { c = await api.get(`/runs/${enc(replayId)}/replay/compare`); }
	catch (e) { toast(tr(e.message), true); return; }
	const a = c.original, b = c.replay;
	const col = (side, title, other) => h("div", { class: "rp-col" + (other ? " new" : "") },
		h("div", { class: "rp-col-head" }, h("b", {}, title),
			h("span", { class: "rp-st " + (side.status === "completed" ? "ok" : "bad") }, side.status === "completed" ? "completed" : "failed"),
			h("span", { class: "small mono muted" }, side.model)),
		side.output ? h("div", { class: "rp-answer md" }, markdown(side.output)) : h("div", { class: "rp-answer" + (side.error ? " bad" : "") }, side.error || "—"),
		h("table", { class: "rp-nums" }, h("tbody", {},
			ROWS.map(([k, label, fmt]) => h("tr", {}, h("td", {}, label), h("td", {}, h("b", {}, fmt(side[k])), other ? delta(k, a, b, fmt) : null))),
			h("tr", {}, h("td", {}, "tools called"), h("td", {}, side.tools.length ? h("span", { class: "mono small" }, side.tools.join(", ")) : h("span", { class: "muted" }, "none"))),
			c.mustUse.length ? h("tr", {}, h("td", {}, tr(`mustUse (${c.mustUse.join(", ")})`)),
				h("td", {}, h("span", { class: "rp-mu " + (side.mustUsePassed === true ? "ok" : side.mustUsePassed === false ? "bad" : "") }, mustUseText(side.mustUsePassed)))) : null)),
		h("button", { class: "btn sm ghost", onclick: () => { close(); openRun && openRun(side.runId); } }, icon("arrow"), "Open its x-ray"));

	const same = (a.output || "").trim() === (b.output || "").trim();
	const close = modal(h("div", { class: "rp" },
		h("div", { class: "eyebrow" }, "Original × redone"),
		h("h2", {}, tr(`from step ${c.number}: ${stepLabel(c.chosen)}`)),
		changeChips(c.changes),
		c.changes?.toolResult !== undefined ? h("details", { class: "rp-edited" }, h("summary", { class: "small" }, tr(`What ${c.changes.tool} returned in the redone run`)),
			h("pre", {}, c.changes.toolResult)) : null,
		h("p", { class: "small rp-verdict" }, same ? "Same answer as the original." : "The answer changed."),
		h("div", { class: "rp-cols" }, col(a, "Original", false), col(b, "Redone", true)),
		h("details", { class: "rp-traces" }, h("summary", {}, "What each one did from the step on"),
			h("div", { class: "rp-cols" },
				h("div", {}, h("div", { class: "eyebrow" }, "Original"), renderTrace(a.trace.filter((e) => e.type !== "run.started"), "")),
				h("div", {}, h("div", { class: "eyebrow" }, "Redone"), renderTrace(b.trace.filter((e) => e.type !== "run.started"), "")))),
		h("div", { class: "rp-go" }, h("button", { class: "btn", onclick: () => { close(); openRun && openRun(c.original.runId); } }, "Redo again from another step"))));
}
