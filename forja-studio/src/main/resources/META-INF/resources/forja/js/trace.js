// The x-ray of a run: every step, who did it, how long it took, and what got repaired.
import { t as tr } from "./i18n.js";
import { h, icon, fmtMs, COLORS } from "./ui.js";
import { fillDecisions, actorName, hhmm } from "./views/users.js";

const ICON = {
	"route": "route", "memory.recalled": "memory", "model.started": "model", "model.completed": "model",
	"model.failed": "model", "tool.started": "tools", "tool.completed": "tools", "tool.failed": "tools",
	"repair": "wrench", "model.escalated": "route", "confirm.required": "approve", "approve.required": "approve", "approve.answered": "approve",
	"step.started": "flow", "step.completed": "flow", "model.notools": "model", "mcp.error": "mcp",
	"run.completed": "spark", "run.failed": "x",
};

function blockKind(block) {
	if (!block) return "tools";
	if (block.startsWith("team:")) return "team";
	if (block.startsWith("mcp:")) return "mcp";
	return { memory: "memory", knowledge: "knowledge", vision: "vision" }[block] || "tools";
}

function short(s, n = 160) {
	s = String(s ?? "");
	return s.length > n ? s.slice(0, n) + "…" : s;
}

/** Where the time of one model call went: waiting (queue or loading), reading the prompt, writing. */
function timing(d) {
	if (d.beforeMs !== undefined) {
		const all = Math.max(1, d.beforeMs + d.writeMs);
		return h("div", { class: "timing" },
			h("div", { class: "tbar" }, h("i", { class: "wait", style: { width: (100 * d.beforeMs / all) + "%" } }), h("i", { class: "write", style: { width: (100 * d.writeMs / all) + "%" } })),
			h("div", { class: "tlab" },
				h("span", { class: "wait" }, tr(`first word after ${fmtMs(d.beforeMs)}`), h("small", {}, " queue, loading and reading the prompt")),
				h("span", { class: "write" }, tr(`wrote ${d.completionTokens} in ${fmtMs(d.writeMs)}`))));
	}
	const total = Math.max(1, d.waitMs + d.readMs + d.writeMs);
	const seg = (ms, cls) => h("i", { class: cls, style: { width: (100 * ms / total) + "%" } });
	return h("div", { class: "timing" },
		h("div", { class: "tbar" }, seg(d.waitMs, "wait"), seg(d.readMs, "read"), seg(d.writeMs, "write")),
		h("div", { class: "tlab" },
			d.waitMs >= 1000 ? h("span", { class: "wait" }, tr(`waited ${fmtMs(d.waitMs)}`), h("small", {}, " in Ollama's queue or loading the model")) : null,
			h("span", { class: "read" }, tr(`read ${d.promptTokens} tokens in ${fmtMs(d.readMs)}`)),
			h("span", { class: "write" }, tr(`wrote ${d.completionTokens} in ${fmtMs(d.writeMs)}`))));
}

/** One line of the trace, or null for events that are not worth a line. */
export function traceLine(e, top) {
	const d = e.data || {};
	const who = d.agent && d.agent !== top ? h("small", {}, tr(`${d.agent} · `)) : null;
	let body, kind = "model", cls = "";
	switch (e.type) {
		case "route": body = [tr(`router ${d.router} said `), h("b", {}, d.decision), tr(` → ${d.model}`), h("small", {}, tr(` (${fmtMs(d.ms)})`))]; kind = "model"; break;
		case "memory.recalled": body = [tr(`recalled ${d.items?.length || 0} memories`), d.items?.length ? h("pre", {}, d.items.join("\n")) : null]; kind = "memory"; break;
		case "model.started": if (d.warm !== false) return null; body = [tr(`loading ${d.model} into memory`), h("small", {}, " cold start: Ollama loads the model first")]; kind = "model"; cls = "repair"; break;
		case "model.completed":
			body = [tr(`${d.model} answered`), d.toolCalls?.length ? tr(` → ${d.toolCalls.join(", ")}`) : "", h("small", {}, tr(` ${fmtMs(d.ms)} · ${d.promptTokens} in / ${d.completionTokens} out · ${d.tokensPerSecond} tok/s`))];
			if (d.writeMs !== undefined) body.push(timing(d));
			kind = "model"; break;
		case "model.failed": body = tr(`model failed: ${d.error}`); cls = "fail"; break;
		case "model.notools": body = d.message; cls = "repair"; break;
		case "model.escalated": body = [h("b", {}, "climbed the ladder: "), tr(`${d.from} → ${d.to}`), d.reason ? h("small", {}, " " + tr(d.reason)) : null]; kind = "model"; cls = "repair"; break;
		case "tool.started": body = [h("b", {}, d.name), h("small", {}, tr(` ${short(d.arguments, 200)}`))]; kind = blockKind(d.block); break;
		case "tool.completed": body = [tr(`${d.name} → `), h("small", {}, fmtMs(d.ms)), h("pre", {}, short(d.result, 600))]; kind = blockKind(d.block); break;
		case "tool.failed": body = tr(`${d.name} failed: ${d.error}`); kind = "tools"; cls = "fail"; break;
		case "repair": body = [h("b", {}, "repaired "), tr(d.detail || ""), d.dropped ? h("details", {}, h("summary", { class: "small muted" }, "what was dropped"), h("pre", {}, d.dropped)) : null]; kind = "tools"; cls = "repair"; break;
		case "confirm.required": body = [h("b", {}, "waiting for your approval: "), tr(`${d.tool} ${short(d.arguments, 200)}`), d.id ? h("small", { class: "us-dec", "data-decision": d.id }) : null]; kind = "approve"; cls = "repair"; if (d.id) fillDecisions(); break;
		case "approve.required": body = [h("b", {}, "waiting for your approval at "), d.step]; kind = "approve"; cls = "repair"; break;
		case "approve.answered": body = [tr(`${d.approved ? "approved" : "rejected"} ${d.comment ? "· " + d.comment : ""}`), d.by ? h("small", { class: "us-dec " + (d.approved ? "yes" : "no") }, tr(`by ${actorName(d.by)} at ${hhmm(d.at)}`)) : null]; kind = "approve"; break;
		case "step.started": body = [h("b", {}, tr(`step ${d.step}`)), tr(` → ${d.agent}`)]; kind = "agent"; break;
		case "step.completed": body = [tr(`step ${d.step} done`), h("pre", {}, short(d.output, 400))]; kind = "agent"; break;
		case "mcp.error": body = tr(`MCP ${d.server} unavailable: ${d.error}`); kind = "mcp"; cls = "fail"; break;
		case "run.failed": body = tr(`run failed: ${d.error}`); cls = "fail"; break;
		default: return null;
	}
	const i = h("span", { class: "i", style: { color: COLORS[kind] || "var(--ink)" } }, icon(ICON[e.type] || "spark"));
	return h("div", { class: "ev " + cls }, h("span", { class: "t" }, fmtMs(e.t)), i, h("div", { class: "w" }, who, body));
}

/** Dollars with as many decimals as a fraction of a cent needs. */
export function usd(v) {
	return v >= 0.01 ? "US$ " + v.toFixed(2) : v >= 0.0001 ? "US$ " + v.toFixed(4) : "< US$ 0.0001";
}

export function metaLine(d) {
	if (!d) return null;
	return h("div", { class: "meta" },
		d.model ? h("span", {}, h("b", {}, d.model)) : null,
		h("span", {}, "total ", h("b", {}, fmtMs(d.durationMs))),
		d.ttftMs ? h("span", {}, "first word ", h("b", {}, fmtMs(d.ttftMs))) : null,
		h("span", {}, h("b", {}, d.completionTokens), " tokens"),
		d.tokensPerSecond ? h("span", {}, h("b", {}, d.tokensPerSecond), " tok/s") : null,
		h("span", {}, h("b", {}, d.toolCalls), " tool calls"),
		d.repairs ? h("span", { style: { color: "var(--ember)" } }, h("b", {}, d.repairs), " repairs") : null,
		d.costUsd ? h("span", { title: "What the hosted model charged for this answer" }, h("b", {}, usd(d.costUsd)), " cost") : null,
	);
}

export function renderTrace(events, top) {
	const lines = events.map((e) => traceLine(e, top)).filter(Boolean);
	return h("div", { class: "trace" }, lines.length ? lines : h("div", { class: "muted small" }, "No steps recorded."));
}
