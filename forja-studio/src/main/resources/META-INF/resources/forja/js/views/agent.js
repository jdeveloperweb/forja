// The agent builder: pick a purpose, then drag a brain, memory, tools, knowledge and teammates
// onto the agent, step by step. The YAML on the right is the whole agent.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, debounce, fmtBytes } from "../ui.js";
import { createCanvas, agentLayout } from "../canvas.js";
import { store, refresh } from "../app.js";

const STEPS = [
	["purpose", "Purpose"], ["brain", "Brain"], ["memory", "Memory"], ["tools", "Tools"],
	["knowledge", "Knowledge"], ["team", "Team"], ["test", "Test"],
];

const TEMPLATES = {
	assistant: {
		label: "Personal assistant", description: "Remembers you, keeps your notes and tasks, asks before acting on others.",
		instructions: "You are a personal assistant. Answer briefly, in the user's language.\nSave lasting facts about the user with remember.",
		tools: ["clock"], memory: { turns: 8, longTerm: true, recall: 3 },
	},
	researcher: {
		label: "Researcher", description: "Finds facts and returns them as short notes with sources.",
		instructions: "You research a topic and return 3 to 6 short factual notes, each with its source.\nDo not write prose. If you cannot verify something, say so.",
		tools: ["clock"], memory: { turns: 4, longTerm: false, recall: 0 },
	},
	writer: {
		label: "Writer", description: "Turns notes into a short, clear text.",
		instructions: "You write short, clear texts from the notes you are given.\nKeep every fact, add nothing, stay under 150 words.",
		tools: [], memory: { turns: 4, longTerm: false, recall: 0 },
	},
	support: {
		label: "Support agent", description: "Answers questions from your documents, and only from them.",
		instructions: "You answer customer questions using only the knowledge base.\nAlways search it first. If the answer is not there, say you do not know and offer a human.",
		tools: [], memory: { turns: 6, longTerm: false, recall: 0 },
	},
	blank: { label: "Blank", description: "", instructions: "", tools: [], memory: { turns: 8, longTerm: true, recall: 3 } },
};

const HINTS = {
	purpose: "What is this agent for? Pick a template or write its instructions in the panel on the right.",
	brain: "Drag a model onto the bench. The first one with tools becomes the brain (chat). Add a small one as router and a big one for reasoning: hard questions go up, easy ones stay fast. A vision model becomes the agent's eyes.",
	memory: "Short-term memory keeps the last turns of the conversation. Long-term memory lets the agent save facts with remember and recall them later, even in a new conversation.",
	tools: "Drag toolsets your app provides, or an MCP server. Mark the tools that act on the world as needing your approval.",
	knowledge: "Attach a knowledge base: the agent gets a search tool over your documents. Create bases in Knowledge.",
	team: "Drag other agents here: they become teammates this agent can delegate to. Each runs with its own model and tools.",
	test: "Save, then try it in the Playground: you will see every step light up on this same bench.",
};

function blank(template = "blank") {
	const t = TEMPLATES[template] || TEMPLATES.blank;
	const chat = (store.overview.models || []).find((m) => m.capabilities.includes("tools"))?.name || "";
	return {
		name: template === "blank" ? "my-agent" : template, description: tr(t.description), instructions: t.instructions,
		models: { chat }, tools: t.tools.filter((x) => store.overview.toolsets.some((s) => s.name === x)),
		confirm: [], memory: { ...t.memory }, mcp: [], knowledge: [], team: [],
		options: { temperature: 0.2, contextWindow: 4096, maxSteps: 8 },
	};
}

/** The blocks around an agent on the bench, shared by the builder and the playground. */
export function agentBlocks(spec, o) {
	const list = [];
	for (const role of ["chat", "router", "reasoning", "vision", "embedding"]) {
		const m = spec.models[role];
		if (!m) continue;
		const info = o.models.find((x) => x.name === m);
		list.push({ id: "model:" + role, kind: role === "vision" ? "vision" : "model", label: role === "chat" ? "brain · chat" : role, title: m,
			body: h("div", { class: "chips" }, info?.parameters ? h("span", { class: "chip" }, info.parameters) : null,
				...(info?.capabilities || []).filter((c) => c !== "completion").map((c) => h("span", { class: "chip" }, c)),
				!info ? h("span", { class: "chip", style: { color: "var(--bad)" } }, "not installed") : null) });
	}
	list.push({ id: "memory:short", kind: "memory", label: "short-term memory", title: tr(`last ${spec.memory.turns} turns`), body: "The conversation, compacted to a window." });
	if (spec.memory.longTerm) list.push({ id: "memory:long", kind: "memory", label: "long-term memory", title: tr(`recall ${spec.memory.recall}`), body: "remember · recall" });
	for (const t of spec.tools) {
		const ts = o.toolsets.find((x) => x.name === t);
		list.push({ id: "tools:" + t, kind: "tools", label: "toolset", title: t,
			body: h("div", { class: "chips" }, ...(ts?.tools || []).map((x) => h("span", { class: "chip" }, (spec.confirm.includes(x.name) ? "🔒 " : "") + x.name)),
				!ts ? h("span", { class: "chip", style: { color: "var(--bad)" } }, "not in this app") : null) });
	}
	spec.mcp.forEach((m) => list.push({ id: "mcp:" + m.name, kind: "mcp", label: "MCP · " + (m.transport || "stdio"), title: m.name, body: m.url || [m.command, ...(m.args || [])].join(" ") }));
	spec.knowledge.forEach((k) => list.push({ id: "knowledge:" + k, kind: "knowledge", label: "knowledge base", title: k, body: "searchKnowledge" }));
	spec.team.forEach((t) => {
		const a = o.agents.find((x) => x.name === t);
		list.push({ id: "team:" + t, kind: "team", label: "teammate", title: t, body: a ? a.models.chat : "missing agent" });
	});
	return list;
}

export async function agentView(name, params) {
	await refresh();
	const o = store.overview;
	let original = name === "new" ? null : name;
	let spec = original ? (await api.get(`/agents/${encodeURIComponent(name)}`)).spec : blank(params.get("template") || "blank");
	normalize(spec);
	let step = original ? "brain" : "purpose";
	let selected = null;
	let dirty = !original;
	let tab = "settings";

	const titleEl = h("div", { class: "title" });
	const dirtyEl = h("span", { class: "badge" });
	const stepsEl = h("div", { class: "steps" });
	const palette = h("aside", { class: "palette" });
	const inspector = h("aside", { class: "inspector" });
	const canvas = createCanvas({
		editable: true,
		hint: "Drag blocks from the left onto the bench",
		onDrop: (item) => { add(item); },
		onSelect: (id) => { selected = id; tab = "settings"; renderInspector(); },
		onRemove: (id) => remove(id),
	});

	const saveBtn = h("button", { class: "btn primary", onclick: save }, icon("save"), "Save");
	const el = h("div", { class: "builder" },
		h("div", { class: "builder-top" },
			h("a", { class: "btn ghost", href: "#/", title: "Back to the workbench" }, "←"),
			swatch("agent"), titleEl, dirtyEl, stepsEl,
			h("div", { style: { flex: 1 } }),
			original ? h("button", { class: "btn danger ghost", onclick: del }, icon("trash")) : null,
			h("button", { class: "btn", onclick: async () => { if (dirty) await save(); location.hash = `#/play/agent/${encodeURIComponent(spec.name)}`; } }, icon("play"), "Test"),
			saveBtn),
		palette, canvas.el, inspector);

	function normalize(s) {
		s.models = s.models || {};
		s.tools = s.tools || []; s.confirm = s.confirm || []; s.mcp = s.mcp || [];
		s.knowledge = s.knowledge || []; s.team = s.team || [];
		s.memory = s.memory || { turns: 8, longTerm: true, recall: 3 };
		s.options = s.options || { temperature: 0.2, contextWindow: 4096, maxSteps: 8 };
	}

	function changed() {
		dirty = true;
		render();
	}

	// ---------- blocks ----------
	function blocks() { return agentBlocks(spec, o); }

	function renderCanvas() {
		const list = blocks();
		const lay = agentLayout(list, canvas.el.clientWidth || 900);
		const nodes = [{ id: "core", core: true, kind: "agent", label: "agent", title: spec.name, x: lay.core.x, y: lay.core.y,
			body: h("div", {}, spec.description || h("span", { class: "muted" }, "Describe what it does →")) }, ...lay.blocks];
		canvas.setGraph({ nodes, wires: lay.blocks.map((b) => ({ from: b.id, to: "core" })) });
		if (selected) canvas.select(selected);
	}

	// ---------- palette ----------
	function item(kind, title, sub, payload, used) {
		const el = h("div", { class: "pal-item" + (used ? " used" : ""), draggable: "true", title: "Drag onto the bench, or tap to add" },
			swatch(kind), h("div", { class: "txt" }, h("b", {}, title), sub ? h("small", {}, sub) : null));
		el.addEventListener("dragstart", (e) => e.dataTransfer.setData("application/x-forja", JSON.stringify(payload)));
		el.addEventListener("click", () => add(payload));
		return el;
	}

	function renderPalette() {
		palette.innerHTML = "";
		palette.append(h("div", { class: "eyebrow" }, tr(`Step ${STEPS.findIndex((s) => s[0] === step) + 1} · ${STEPS.find((s) => s[0] === step)[1]}`)), h("p", { class: "hint" }, HINTS[step]));
		if (step === "purpose") {
			for (const [key, t] of Object.entries(TEMPLATES)) {
				palette.append(h("div", { class: "pal-item", onclick: () => applyTemplate(key) }, swatch("agent"), h("div", { class: "txt" }, h("b", {}, t.label), h("small", {}, tr(t.description) || "Start from nothing"))));
			}
		}
		if (step === "brain") {
			palette.append(h("h4", { class: "eyebrow" }, "Installed models"));
			const models = [...o.models].sort((a, b) => a.size - b.size);
			if (!models.length) palette.append(h("p", { class: "hint" }, "No models: run ollama pull qwen2.5:7b"));
			for (const m of models) {
				const caps = m.capabilities.filter((c) => c !== "completion");
				palette.append(item(caps.includes("vision") && !caps.includes("tools") ? "vision" : "model", m.name,
					tr(`${m.parameters || ""} · ${fmtBytes(m.size)} · ${caps.join(", ") || "chat only"}${m.loaded ? " · loaded" : ""}`),
					{ type: "model", name: m.name, caps }, Object.values(spec.models).includes(m.name)));
			}
		}
		if (step === "memory") {
			palette.append(item("memory", "Long-term memory", "remember and recall facts across conversations", { type: "memory" }, spec.memory.longTerm));
			palette.append(h("p", { class: "hint", style: { marginTop: "10px" } }, "Short-term memory is always on: tune its window on the bench."));
		}
		if (step === "tools") {
			palette.append(h("h4", { class: "eyebrow" }, "Toolsets in this app"));
			for (const t of o.toolsets) palette.append(item("tools", t.name, t.description || t.tools.map((x) => x.name).join(", "), { type: "tools", name: t.name }, spec.tools.includes(t.name)));
			palette.append(h("h4", { class: "eyebrow" }, "MCP"));
			palette.append(item("mcp", "MCP server", "connect any MCP server (stdio or HTTP)", { type: "mcp" }));
		}
		if (step === "knowledge") {
			if (!o.knowledge.length) palette.append(h("p", { class: "hint" }, "No knowledge base yet."));
			for (const k of o.knowledge) palette.append(item("knowledge", k.name, tr(`${k.documents} docs · ${k.chunks} chunks`), { type: "knowledge", name: k.name }, spec.knowledge.includes(k.name)));
			palette.append(h("a", { class: "btn", href: "#/knowledge", style: { marginTop: "6px" } }, icon("plus"), "Create a base"));
		}
		if (step === "team") {
			const others = o.agents.filter((a) => a.name !== spec.name && a.name !== original);
			if (!others.length) palette.append(h("p", { class: "hint" }, "Create another agent first."));
			for (const a of others) palette.append(item("team", a.name, a.description || a.models.chat, { type: "team", name: a.name }, spec.team.includes(a.name)));
		}
		if (step === "test") {
			palette.append(h("button", { class: "btn primary", onclick: async () => { if (dirty) await save(); location.hash = `#/play/agent/${encodeURIComponent(spec.name)}`; } }, icon("play"), "Open in Playground"));
			palette.append(h("a", { class: "btn", href: `#/crivo/${encodeURIComponent(spec.name)}`, style: { marginTop: "8px" } }, icon("crivo"), "Run the Crivo"));
		}
	}

	function applyTemplate(key) {
		const tpl = blank(key);
		if (original) {
			// an agent that exists keeps its tools, memory and team: a template only rewrites its instructions
			if (!confirm(tr("Replace the instructions of this agent with the template? Its tools, memory and team stay."))) return;
			spec.instructions = tpl.instructions;
			if (!spec.description) spec.description = tpl.description;
		}
		else {
			spec = { ...tpl, models: spec.models.chat ? spec.models : tpl.models };
		}
		normalize(spec);
		changed();
		toast(tr(`${TEMPLATES[key].label} applied`));
	}

	function add(p) {
		if (p.type === "model") {
			const role = p.caps.includes("embedding") ? "embedding"
				: p.caps.includes("vision") && !p.caps.includes("tools") ? "vision"
					: !spec.models.chat ? "chat" : !spec.models.router ? "router" : !spec.models.reasoning ? "reasoning" : "chat";
			spec.models[role] = p.name;
			selected = "model:" + role;
			toast(tr(`${p.name} → ${role}`));
		}
		if (p.type === "memory") { spec.memory.longTerm = true; if (!spec.memory.recall) spec.memory.recall = 3; selected = "memory:long"; }
		if (p.type === "tools" && !spec.tools.includes(p.name)) { spec.tools.push(p.name); selected = "tools:" + p.name; }
		if (p.type === "knowledge" && !spec.knowledge.includes(p.name)) { spec.knowledge.push(p.name); selected = "knowledge:" + p.name; }
		if (p.type === "team" && !spec.team.includes(p.name)) { spec.team.push(p.name); selected = "team:" + p.name; }
		if (p.type === "mcp") {
			let n = 1;
			while (spec.mcp.some((m) => m.name === `server-${n}`)) n++;
			spec.mcp.push({ name: `server-${n}`, transport: "stdio", command: "npx", args: ["-y", "@modelcontextprotocol/server-filesystem", "."] });
			selected = "mcp:" + `server-${n}`;
		}
		tab = "settings";
		changed();
	}

	function remove(id) {
		const [kind, key] = id.split(":");
		if (kind === "model") delete spec.models[key];
		if (kind === "memory" && key === "long") spec.memory.longTerm = false;
		if (kind === "tools") {
			spec.tools = spec.tools.filter((t) => t !== key);
			const names = (o.toolsets.find((x) => x.name === key)?.tools || []).map((t) => t.name);
			spec.confirm = spec.confirm.filter((c) => !names.includes(c));
		}
		if (kind === "mcp") spec.mcp = spec.mcp.filter((m) => m.name !== key);
		if (kind === "knowledge") spec.knowledge = spec.knowledge.filter((k) => k !== key);
		if (kind === "team") spec.team = spec.team.filter((t) => t !== key);
		if (selected === id) selected = null;
		changed();
	}

	// ---------- inspector ----------
	const preview = debounce(async (pre, linesEl) => {
		try {
			const r = await api.post("/agents/preview", spec);
			pre.textContent = r.yaml;
			pre.style.borderColor = "";
			linesEl.textContent = r.yaml.trim().split("\n").length;
		}
		catch (e) { pre.textContent = e.message; pre.style.borderColor = "var(--bad)"; }
	}, 250);

	function field(label, input, help) {
		return h("label", { class: "field" }, h("span", {}, label), input, help ? h("small", { class: "muted" }, help) : null);
	}

	function text(value, set, attrs = {}) {
		return h("input", { class: "input", value: value ?? "", ...attrs, oninput: (e) => { set(e.target.value); dirty = true; renderTop(); debouncedCanvas(); } });
	}

	const debouncedCanvas = debounce(() => renderCanvas(), 400);

	function renderInspector() {
		inspector.innerHTML = "";
		inspector.append(h("div", { class: "tabs" },
			h("button", { class: tab === "settings" ? "on" : "", onclick: () => { tab = "settings"; renderInspector(); } }, "Settings"),
			h("button", { class: tab === "yaml" ? "on" : "", onclick: () => { tab = "yaml"; renderInspector(); } }, "YAML")));
		const body = h("div", { class: "body" });
		inspector.append(body);
		if (tab === "yaml") {
			const pre = h("pre", { class: "yaml" }, "…");
			const lines = h("span", { class: "lines" }, "–");
			body.append(h("div", { class: "row", style: { alignItems: "baseline", marginBottom: "10px" } }, lines, h("span", { class: "muted" }, "lines: that is the whole agent.")), pre,
				h("p", { class: "muted small" }, tr(`Saved as agents/${spec.name}.yaml. Commit it, review it, share it.`)));
			preview(pre, lines);
			return;
		}
		const [kind, key] = (selected || "core").split(":");
		if (kind === "core" || !selected) {
			body.append(
				field("Name", text(spec.name, (v) => { spec.name = v.toLowerCase().replace(/[^a-z0-9-]/g, "-"); })),
				field("What it does", text(spec.description, (v) => { spec.description = v; })),
				field("Instructions", h("textarea", { class: "input", rows: 9, oninput: (e) => { spec.instructions = e.target.value; dirty = true; renderTop(); } }, spec.instructions || "")),
				h("div", { class: "templates" }, Object.entries(TEMPLATES).filter(([k]) => k !== "blank").map(([k, t]) => h("button", { class: "btn", onclick: () => applyTemplate(k) }, t.label))),
				h("h4", { class: "eyebrow", style: { margin: "18px 0 10px" } }, "Generation"),
				field("Temperature", text(spec.options.temperature, (v) => { spec.options.temperature = parseFloat(v) || 0; }, { type: "number", step: "0.1", min: "0", max: "2" }), "Low is better for tools."),
				field("Context window", text(spec.options.contextWindow, (v) => { spec.options.contextWindow = parseInt(v) || 4096; }, { type: "number", step: "1024" }), "Keep it equal for agents sharing a model: Ollama reloads the model when it changes."),
				field("Max steps", text(spec.options.maxSteps, (v) => { spec.options.maxSteps = parseInt(v) || 8; }, { type: "number", min: "1", max: "30" }), "Model calls per answer before it must reply."),
			);
		}
		else if (kind === "model") {
			const sel = h("select", { class: "input", onchange: (e) => { spec.models[key] = e.target.value; changed(); } },
				o.models.map((m) => h("option", { value: m.name, selected: m.name === spec.models[key] ? "selected" : null }, m.name)));
			const roleSel = h("select", { class: "input", onchange: (e) => { const v = spec.models[key]; delete spec.models[key]; spec.models[e.target.value] = v; selected = "model:" + e.target.value; changed(); } },
				["chat", "router", "reasoning", "vision", "embedding"].map((r) => h("option", { value: r, selected: r === key ? "selected" : null }, r)));
			const info = o.models.find((m) => m.name === spec.models[key]);
			body.append(field("Model", sel), field("Role", roleSel),
				h("p", { class: "muted small" }, {
					chat: "Drives the loop and calls the tools. Needs native tool calling.",
					router: "Reads each request first and sends only the hard ones to the reasoning model. Use a small, fast one.",
					reasoning: "Only used when the router says HARD. Can be big and slow.",
					vision: "The agent's eyes: it does not need tools, the chat model calls it through lookAtImage.",
					embedding: "Turns memories and documents into vectors for search by meaning.",
				}[key]),
				info && key === "chat" && !info.capabilities.includes("tools") ? h("p", { class: "lesson" }, tr(`${info.name} has no native tool calling: as the brain, it will run as a plain chat model.`)) : null,
				h("button", { class: "btn danger", onclick: () => remove(selected) }, icon("trash"), "Remove"));
		}
		else if (kind === "memory") {
			body.append(field("Short-term window (turns)", text(spec.memory.turns, (v) => { spec.memory.turns = parseInt(v) || 8; }, { type: "number", min: "1", max: "50" }), "Older turns are compacted away, so small context windows stay small."));
			if (key === "long" || spec.memory.longTerm) {
				body.append(h("label", { class: "toggle field" }, h("input", { type: "checkbox", checked: spec.memory.longTerm ? "checked" : null, onchange: (e) => { spec.memory.longTerm = e.target.checked; changed(); } }), "Long-term memory"),
					field("Facts recalled before each answer", text(spec.memory.recall, (v) => { spec.memory.recall = parseInt(v) || 0; }, { type: "number", min: "0", max: "10" })),
					h("p", { class: "muted small" }, tr(`Search uses ${o.embeddingModel || "word matching"}${o.embeddingModel && !o.models.some((m) => m.name.startsWith(o.embeddingModel)) ? " (not installed: word matching for now)" : ""}.`)),
					original ? h("a", { class: "btn", href: `#/memory/${encodeURIComponent(spec.name)}` }, icon("memory"), "See what it remembers") : null);
			}
		}
		else if (kind === "tools") {
			const ts = o.toolsets.find((x) => x.name === key);
			body.append(h("p", { class: "muted" }, ts?.description || ""), h("h4", { class: "eyebrow", style: { margin: "6px 0 8px" } }, "Tools · tick the ones that need your approval"));
			for (const t of ts?.tools || []) {
				body.append(h("label", { class: "toggle", style: { display: "flex", alignItems: "flex-start", marginBottom: "10px" } },
					h("input", { type: "checkbox", checked: spec.confirm.includes(t.name) ? "checked" : null, onchange: (e) => {
						spec.confirm = e.target.checked ? [...new Set([...spec.confirm, t.name])] : spec.confirm.filter((c) => c !== t.name);
						changed();
					} }),
					h("span", {}, h("b", { class: "mono" }, t.name), h("br"), h("small", { class: "muted" }, t.description))));
			}
			body.append(h("button", { class: "btn danger", onclick: () => remove(selected) }, icon("trash"), "Remove toolset"));
		}
		else if (kind === "mcp") {
			const m = spec.mcp.find((x) => x.name === key);
			if (!m) return;
			const upd = () => { dirty = true; renderTop(); debouncedCanvas(); };
			body.append(
				field("Name", text(m.name, (v) => { m.name = v; selected = "mcp:" + v; })),
				field("Transport", h("select", { class: "input", onchange: (e) => { m.transport = e.target.value; changed(); } },
					["stdio", "http"].map((t) => h("option", { value: t, selected: t === (m.transport || "stdio") ? "selected" : null }, t)))),
				(m.transport || "stdio") === "stdio"
					? [field("Command", text(m.command, (v) => { m.command = v; upd(); })), field("Arguments (space separated)", text((m.args || []).join(" "), (v) => { m.args = v.split(" ").filter(Boolean); upd(); }))]
					: field("URL", text(m.url, (v) => { m.url = v; upd(); }), "Streamable HTTP endpoint"),
				field("Only these tools (optional)", text((m.tools || []).join(", "), (v) => { m.tools = v.split(",").map((s) => s.trim()).filter(Boolean); upd(); }), "Small models choose better among few tools."),
				h("button", { class: "btn danger", onclick: () => remove(selected) }, icon("trash"), "Remove"));
		}
		else if (kind === "knowledge") {
			const k = o.knowledge.find((x) => x.name === key);
			body.append(h("p", {}, k ? tr(`${k.documents} documents · ${k.chunks} chunks`) : "This base is empty."), h("p", { class: "muted small" }, "The agent gets searchKnowledge and decides when to use it."),
				h("a", { class: "btn", href: `#/knowledge/${encodeURIComponent(key)}` }, icon("knowledge"), "Open the base"), " ",
				h("button", { class: "btn danger", onclick: () => remove(selected) }, icon("trash"), "Remove"));
		}
		else if (kind === "team") {
			const a = o.agents.find((x) => x.name === key);
			body.append(h("p", {}, a?.description || ""), h("p", { class: "muted small" }, tr(`Becomes a tool named "${key}": this agent writes it a task, and gets its answer back. The teammate runs with its own model (${a?.models.chat || "?"}) and tools, in a conversation of its own.`)),
				h("a", { class: "btn", href: `#/agent/${encodeURIComponent(key)}` }, icon("agent"), "Open teammate"), " ",
				h("button", { class: "btn danger", onclick: () => remove(selected) }, icon("trash"), "Remove"));
		}
	}

	function renderSteps() {
		stepsEl.innerHTML = "";
		const done = {
			purpose: !!spec.instructions, brain: !!spec.models.chat, memory: true, tools: spec.tools.length + spec.mcp.length > 0,
			knowledge: spec.knowledge.length > 0, team: spec.team.length > 0, test: !dirty && !!original,
		};
		STEPS.forEach(([k, label], i) => stepsEl.append(h("button", { class: (k === step ? "on " : "") + (done[k] ? "done" : ""), onclick: () => { step = k; renderPalette(); renderSteps(); } }, h("b", {}, i + 1), label)));
	}

	function renderTop() {
		titleEl.textContent = spec.name;
		dirtyEl.textContent = tr(dirty ? "unsaved" : "saved");
		dirtyEl.className = "badge" + (dirty ? " loaded" : "");
	}

	function render() {
		renderTop();
		renderSteps();
		renderPalette();
		renderCanvas();
		renderInspector();
	}

	async function save() {
		try {
			const r = await api.put(`/agents/${encodeURIComponent(original || spec.name)}`, spec);
			spec = r.spec;
			normalize(spec);
			const renamed = original !== spec.name;
			original = spec.name;
			dirty = false;
			await refresh();
			if (renamed) history.replaceState(null, "", `#/agent/${encodeURIComponent(spec.name)}`);
			render();
			toast("Saved");
		}
		catch (e) { toast(e.message, true); }
	}

	async function del() {
		if (!confirm(tr(`Delete the agent ${original}?`))) return;
		await api.del(`/agents/${encodeURIComponent(original)}`);
		await refresh();
		location.hash = "#/";
	}

	setTimeout(render, 0);
	return { el };
}
