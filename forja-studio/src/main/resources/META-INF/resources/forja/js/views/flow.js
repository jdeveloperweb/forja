// The flow builder: drag agents onto the bench, wire them in order, put yourself in the loop.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, debounce } from "../ui.js";
import { createCanvas, draggable } from "../canvas.js";
import { store, refresh } from "../app.js";

export const STEP_W = 250;

/** A flow is one line of steps: they sit in order, left to right, wrapping into rows. */
export function flowNodes(flow, agents, opts = {}) {
	const cols = Math.max(1, opts.cols || 99);
	const nodes = flow.steps.map((s, i) => {
		const kind = s.type === "approve" ? "approve" : s.type === "parallel" ? "parallel" : "agent";
		const a = agents.find((x) => x.name === s.agent);
		const body = kind === "approve" ? h("div", {}, s.question || "Continue?")
			: kind === "parallel" ? h("div", { class: "chips" }, (s.agents || []).map((n) => h("span", { class: "chip" }, n)))
				: h("div", { class: "chips" }, a ? h("span", { class: "chip", style: { "--k": "var(--c-model)" } }, h("i"), a.models.chat) : h("span", { class: "chip", style: { color: "var(--bad)" } }, "missing agent"),
					...(a?.tools || []).slice(0, 2).map((t) => h("span", { class: "chip", style: { "--k": "var(--c-tools)" } }, h("i"), t)),
					...(a?.team || []).map((t) => h("span", { class: "chip", style: { "--k": "var(--c-team)" } }, h("i"), t)));
		return {
			id: s.id, kind, order: i + 1, ports: { in: i > 0, out: opts.editable || i < flow.steps.length - 1 },
			label: kind === "approve" ? "you approve" : kind === "parallel" ? "side by side" : s.agent,
			title: s.id, x: 40 + (i % cols) * STEP_W, y: 50 + Math.floor(i / cols) * 180, body,
		};
	});
	const wires = [];
	for (let i = 1; i < flow.steps.length; i++) wires.push({ from: flow.steps[i - 1].id, to: flow.steps[i].id, flow: i % cols !== 0, wrap: i % cols === 0 });
	return { nodes, wires };
}

export async function flowView(name) {
	await refresh();
	const o = store.overview;
	let original = name === "new" ? null : name;
	let flow = original ? (await api.get(`/flows/${encodeURIComponent(name)}`)).spec : { name: "my-flow", description: "", steps: [] };
	let selected = null;
	let dirty = !original;
	let tab = "settings";

	const titleEl = h("div", { class: "title" });
	const dirtyEl = h("span", { class: "badge" });
	const palette = h("aside", { class: "palette" });
	const inspector = h("aside", { class: "inspector" });
	const canvas = createCanvas({
		editable: true,
		hint: "Drag agents here, in the order they should work",
		onDrop: (p, x) => add(p, Math.max(0, Math.round((x - 40) / STEP_W))),
		onSelect: (id) => { selected = id; tab = "settings"; renderInspector(); },
		onConnect: (from, to) => connect(from, to),
		onRemove: (id) => { flow.steps = flow.steps.filter((s) => s.id !== id); if (selected === id) selected = null; changed(); },
	});

	const el = h("div", { class: "builder" },
		h("div", { class: "builder-top" },
			h("a", { class: "btn ghost", href: "#/flows" }, "←"), swatch("flow"), h("div", { class: "where" }, h("div", { class: "eyebrow" }, "Flow"), titleEl), dirtyEl,
			h("span", { class: "muted small" }, "Steps run in order. Pull a wire from a step's dot to another to move it right after."),
			h("div", { style: { flex: 1 } }),
			original ? h("button", { need: "editor", class: "btn danger ghost", onclick: del }, icon("trash")) : null,
			h("button", { class: "btn", onclick: async () => { if (dirty) await save(); location.hash = `#/play/flow/${encodeURIComponent(flow.name)}`; } }, icon("play"), "Run"),
			h("button", { need: "editor", class: "btn primary", onclick: save }, icon("save"), "Save")),
		palette, canvas.el, inspector);

	function changed() { dirty = true; render(); }

	function uniqueId(base) {
		let id = base.toLowerCase().replace(/[^a-z0-9-]/g, "-"), n = 2;
		while (flow.steps.some((s) => s.id === id)) id = tr(`${base}-${n++}`);
		return id;
	}

	/** Adds a step at a place in the line (the end when none is given). */
	function add(p, at) {
		let step;
		if (p.type === "agent") {
			const target = selected && flow.steps.find((s) => s.id === selected && s.type === "parallel");
			if (target && at === undefined) { target.agents = [...new Set([...(target.agents || []), p.name])]; changed(); return; }
			step = { id: uniqueId(p.name), agent: p.name };
		}
		if (p.type === "approve") step = { id: uniqueId("approve"), type: "approve", question: tr("Does this look right?") };
		if (p.type === "parallel") step = { id: uniqueId("together"), type: "parallel", agents: o.agents.slice(0, 2).map((a) => a.name) };
		flow.steps.splice(at === undefined ? flow.steps.length : Math.min(at, flow.steps.length), 0, step);
		selected = step.id;
		changed();
	}

	/** Wiring A to B puts B right after A: a flow is one line of steps. */
	function connect(from, to) {
		const moving = flow.steps.find((s) => s.id === to);
		const rest = flow.steps.filter((s) => s.id !== to);
		const at = rest.findIndex((s) => s.id === from);
		rest.splice(at + 1, 0, moving);
		flow.steps = rest;
		changed();
		toast(tr(`${to} now runs after ${from}`));
	}

	function renderPalette() {
		palette.innerHTML = "";
		palette.append(h("div", { class: "eyebrow" }, "Parts"), h("div", { class: "lead" }, "Agents"), h("p", { class: "hint" }, "Each step is an agent with its own model, tools and a fresh conversation. It gets what you send, or the step before, and its answer goes on."));
		for (const a of o.agents) {
			const it = draggable(h("div", { class: "pal-item" }, swatch("agent"), h("div", { class: "txt" }, h("b", {}, a.name), h("small", {}, a.models.chat)), h("span", { class: "grip" }, "⋮⋮")), { type: "agent", name: a.name }, "agent");
			it.addEventListener("click", () => add({ type: "agent", name: a.name }));
			palette.append(it);
		}
		palette.append(h("a", { need: "editor", class: "btn", href: "#/agent/new", style: { margin: "4px 0 10px" } }, icon("plus"), "New agent"));
		palette.append(h("h4", { class: "eyebrow" }, "Control"));
		for (const [type, title, sub] of [["approve", "You approve", "the flow waits for your yes"], ["parallel", "Side by side", "several agents at once, answers joined"]]) {
			const it = draggable(h("div", { class: "pal-item" }, swatch(type), h("div", { class: "txt" }, h("b", {}, title), h("small", {}, sub)), h("span", { class: "grip" }, "⋮⋮")), { type }, type);
			it.addEventListener("click", () => add({ type }));
			palette.append(it);
		}
	}

	const preview = debounce((pre) => { pre.textContent = toYaml(flow); }, 100);

	function field(label, input, help) {
		return h("label", { class: "field" }, h("span", {}, label), input, help ? h("small", { class: "muted" }, help) : null);
	}

	function renderInspector() {
		inspector.innerHTML = "";
		inspector.append(h("div", { class: "tabs" },
			h("button", { class: tab === "settings" ? "on" : "", onclick: () => { tab = "settings"; renderInspector(); } }, "Settings"),
			h("button", { class: tab === "yaml" ? "on" : "", onclick: () => { tab = "yaml"; renderInspector(); } }, "YAML")));
		const body = h("div", { class: "body" });
		inspector.append(body);
		if (tab === "yaml") { const pre = h("pre", { class: "yaml" }); body.append(pre); preview(pre); return; }
		const s = flow.steps.find((x) => x.id === selected);
		const set = (fn) => (e) => { fn(e.target.value); dirty = true; renderTop(); };
		if (!s) {
			body.append(field("Name", h("input", { class: "input", value: flow.name, oninput: set((v) => { flow.name = v.toLowerCase().replace(/[^a-z0-9-]/g, "-"); titleEl.textContent = flow.name; }) })),
				field("What it does", h("input", { class: "input", value: flow.description || "", oninput: set((v) => { flow.description = v; }) })),
				h("p", { class: "muted small" }, tr(`${flow.steps.length} steps. Click a step to edit it.`)));
			return;
		}
		body.append(field("Step id", h("input", { class: "input", value: s.id, onchange: (e) => { const v = e.target.value.toLowerCase().replace(/[^a-z0-9-]/g, "-"); s.id = v; selected = v; changed(); } })));
		if (!s.type || s.type === "agent") {
			body.append(field("Agent", h("select", { class: "input", onchange: (e) => { s.agent = e.target.value; changed(); } }, o.agents.map((a) => h("option", { value: a.name, selected: a.name === s.agent ? "selected" : null }, a.name)))));
		}
		if (s.type === "parallel") {
			body.append(h("div", { class: "field" }, h("span", {}, "Agents running side by side"),
				o.agents.map((a) => h("label", { class: "toggle", style: { display: "flex" } }, h("input", { type: "checkbox", checked: (s.agents || []).includes(a.name) ? "checked" : null, onchange: (e) => {
					s.agents = e.target.checked ? [...new Set([...(s.agents || []), a.name])] : (s.agents || []).filter((n) => n !== a.name); changed();
				} }), a.name))));
		}
		if (s.type === "approve") {
			body.append(field("Question", h("input", { class: "input", value: s.question || "", oninput: set((v) => { s.question = v; }) }), "You see the previous answer and approve, or stop the flow with a note."));
		}
		else {
			const ta = h("textarea", { class: "input", rows: 7, placeholder: "Empty: the previous answer goes in as is.", oninput: set((v) => { s.input = v; }) }, s.input || "");
			const ids = ["input", "previous", ...flow.steps.slice(0, flow.steps.indexOf(s)).map((x) => x.id)];
			body.append(field("What this step receives", ta),
				h("div", { class: "templates" }, ids.map((id) => h("button", { class: "btn", onclick: () => { ta.value += tr(`{{${id}}}`); s.input = ta.value; dirty = true; renderTop(); } }, tr(`{{${id}}}`)))));
		}
		body.append(h("button", { class: "btn danger", style: { marginTop: "12px" }, onclick: () => { flow.steps = flow.steps.filter((x) => x !== s); selected = null; changed(); } }, icon("trash"), "Remove step"));
	}

	function renderTop() {
		titleEl.textContent = flow.name;
		dirtyEl.textContent = tr(dirty ? "unsaved" : "saved");
		dirtyEl.className = "badge" + (dirty ? " loaded" : "");
	}

	function render() {
		renderTop();
		renderPalette();
		canvas.setGraph(flowNodes(flow, o.agents, { editable: true, cols: Math.max(3, Math.floor(((canvas.el.clientWidth || 1000) - 40) / STEP_W)) }));
		if (selected) canvas.select(selected);
		renderInspector();
	}

	async function save() {
		flow.steps.forEach((st) => { delete st.x; delete st.y; });
		try {
			const r = await api.put(`/flows/${encodeURIComponent(original || flow.name)}`, flow);
			flow = r.spec;
			const renamed = original !== flow.name;
			original = flow.name;
			dirty = false;
			await refresh();
			if (renamed) history.replaceState(null, "", `#/flow/${encodeURIComponent(flow.name)}`);
			render();
			toast("Saved");
		}
		catch (e) { toast(e.message, true); }
	}

	async function del() {
		if (!confirm(tr(`Delete the flow ${original}?`))) return;
		await api.del(`/flows/${encodeURIComponent(original)}`);
		location.hash = "#/flows";
	}

	setTimeout(render, 0);
	return { el };
}

/** A readable YAML of the flow, as it will be saved. */
function toYaml(flow) {
	const q = (v) => (/[:{}\[\],#&*!|>'"%@`\n]/.test(v) || /^\s|\s$/.test(v) ? JSON.stringify(v) : v);
	const lines = [`name: ${flow.name}`];
	if (flow.description) lines.push(`description: ${q(flow.description)}`);
	lines.push("steps:");
	for (const s of flow.steps) {
		lines.push(`  - id: ${s.id}`);
		if (s.type && s.type !== "agent") lines.push(`    type: ${s.type}`);
		if (s.agent && (!s.type || s.type === "agent")) lines.push(`    agent: ${s.agent}`);
		if (s.agents && s.type === "parallel") lines.push(`    agents: [${s.agents.join(", ")}]`);
		if (s.question && s.type === "approve") lines.push(`    question: ${q(s.question)}`);
		if (s.input) lines.push("    input: |", ...s.input.split("\n").map((l) => "      " + l));
	}
	return lines.join("\n");
}
