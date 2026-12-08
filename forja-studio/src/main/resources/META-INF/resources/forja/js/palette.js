// The command palette (Ctrl+K): go anywhere, open anything, make something new, by typing.
import { t as tr } from "./i18n.js";
import { h, icon, swatch } from "./ui.js";
import { store, refresh } from "./app.js";
import { api } from "./api.js";

let open = null;

export async function openPalette() {
	if (open) { open.close(); return; }
	const o = store.overview || await refresh();
	let tools = [];
	try { tools = await api.get("/tools"); } catch { /* the list still works without them */ }
	const enc = encodeURIComponent;
	const items = [
		...o.agents.map((a) => ({ kind: "agent", label: a.name, sub: a.description || a.models.chat, go: `#/agent/${enc(a.name)}`, alt: `#/play/agent/${enc(a.name)}` })),
		...o.flows.map((f) => ({ kind: "flow", label: f.name, sub: f.description || "", go: `#/flow/${enc(f.name)}`, alt: `#/play/flow/${enc(f.name)}` })),
		...tools.filter((t) => t.source === "http").map((t) => ({ kind: "tools", label: t.name, sub: t.description, go: `#/tool/${enc(t.name)}` })),
		{ kind: "plus", label: tr("New agent"), sub: tr("start from a template"), go: "#/agent/new" },
		{ kind: "plus", label: tr("New flow"), sub: tr("line agents up"), go: "#/flow/new" },
		{ kind: "plus", label: tr("New tool"), sub: tr("call any API, no code"), go: "#/tool/new" },
		{ kind: "key", label: tr("Connect a paid model"), sub: "OpenAI, Anthropic, Gemini, Groq…", go: "#/models/hosted" },
		{ kind: "plug", label: tr("Integrations"), sub: tr("use your agents from any system"), go: "#/integrations" },
		{ kind: "play", label: "Playground", sub: tr("talk to an agent"), go: "#/play" },
		{ kind: "crivo", label: "Crivo", sub: tr("test an agent against cases"), go: "#/crivo" },
		{ kind: "metrics", label: tr("Metrics"), sub: tr("speed, tokens, cost"), go: "#/metrics" },
		{ kind: "model", label: tr("Models & keys"), sub: tr("local and hosted"), go: "#/models" },
	];
	const input = h("input", { class: "pal-input", placeholder: tr("Go to or create… (agents, flows, tools, pages)") });
	const list = h("div", { class: "pal-list" });
	let sel = 0;
	let shown = items;
	const draw = () => {
		const q = input.value.trim().toLowerCase();
		shown = !q ? items : items.filter((i) => (i.label + " " + i.sub).toLowerCase().includes(q));
		sel = Math.min(sel, Math.max(0, shown.length - 1));
		list.replaceChildren(...shown.slice(0, 40).map((i, n) => h("button", { class: "pal-row" + (n === sel ? " on" : ""), onmouseenter: () => { sel = n; draw(); }, onclick: () => pick(i) },
			["agent", "flow", "tools", "model"].includes(i.kind) ? swatch(i.kind) : h("span", { class: "ic" }, icon(i.kind)),
			h("span", { class: "grow" }, h("b", {}, i.label), h("small", {}, i.sub)),
			i.alt ? h("kbd", {}, "⇧↵ " + tr("run")) : null)));
		if (!shown.length) list.append(h("div", { class: "muted small", style: { padding: "14px" } }, "Nothing with that name."));
	};
	const pick = (i, run) => { location.hash = run && i.alt ? i.alt : i.go; close(); };
	input.addEventListener("input", () => { sel = 0; draw(); });
	input.addEventListener("keydown", (e) => {
		if (e.key === "ArrowDown") { sel = Math.min(sel + 1, shown.length - 1); draw(); e.preventDefault(); }
		else if (e.key === "ArrowUp") { sel = Math.max(sel - 1, 0); draw(); e.preventDefault(); }
		else if (e.key === "Enter" && shown[sel]) pick(shown[sel], e.shiftKey);
		else if (e.key === "Escape") close();
	});
	const bg = h("div", { class: "pal-bg", onclick: (e) => { if (e.target === bg) close(); } },
		h("div", { class: "pal" }, h("div", { class: "pal-top" }, icon("search"), input, h("kbd", {}, "esc")), list,
			h("div", { class: "pal-foot" }, h("span", {}, h("kbd", {}, "↑↓"), " move"), h("span", {}, h("kbd", {}, "↵"), " open"), h("span", {}, h("kbd", {}, "⇧↵"), " run in the Playground"))));
	function close() { bg.remove(); open = null; }
	open = { close };
	document.body.append(bg);
	draw();
	input.focus();
}
