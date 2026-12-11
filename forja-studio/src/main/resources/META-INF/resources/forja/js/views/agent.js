// The agent builder: pick a purpose, then drag a brain, memory, tools, knowledge and teammates
// onto the agent, step by step. The YAML on the right is the whole agent.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, debounce, fmtBytes } from "../ui.js";
import { createCanvas, agentLayout, draggable } from "../canvas.js";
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
	extractor: {
		label: "Data extractor", description: "Reads a document or message and returns the fields as JSON, checked against a schema.",
		instructions: "You extract data from the text you are given.\nAnswer only with a JSON object with the fields of the schema. Use null for a field that is not in the text: never guess.",
		tools: [], memory: { turns: 2, longTerm: false, recall: 0 },
		options: { output: { type: "object", required: ["name", "date", "total"], properties: { name: { type: "string" }, date: { type: "string" }, total: { type: ["number", "null"] } } } },
	},
	triage: {
		label: "Triage", description: "Sorts incoming messages by topic and urgency, as JSON, for a webhook or a queue.",
		instructions: "You read one incoming message and classify it.\nAnswer only with JSON: category, urgency (low, normal or high) and a one-line summary.",
		tools: [], memory: { turns: 1, longTerm: false, recall: 0 },
		options: { output: { type: "object", required: ["category", "urgency", "summary"], properties: { category: { type: "string", enum: ["billing", "support", "sales", "other"] }, urgency: { type: "string", enum: ["low", "normal", "high"] }, summary: { type: "string", maxLength: 160 } } } },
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

/** The agent loop, in five moves. The Playground lights each one as it happens. */
export const LOOP = [["recall", "Recall"], ["route", "Route"], ["think", "Think"], ["act", "Act"], ["answer", "Answer"]];

export function loopStrip() {
	return h("div", { class: "loop", title: "Every answer goes around this loop: recall what it knows, pick a model, think, use tools, answer." },
		LOOP.map(([k, label]) => h("span", { "data-k": k }, label)));
}

export const LANGUAGES = [
	["auto", "Same as the person writing"], ["pt-BR", "Português (Brasil)"], ["en", "English"], ["es", "Español"],
	["pt-PT", "Português (Portugal)"], ["fr", "Français"], ["de", "Deutsch"], ["it", "Italiano"],
];

const WHAT = {
	core: ["The agent", "Its instructions say who it is and what it is for. On every message it goes around the loop: recall, route, think, act, answer."],
	chat: ["The brain", "Drives the loop: reads the conversation, decides which tool to call, writes the answer. Needs native tool calling."],
	router: ["The router", "A small, fast model reads each request first and sends only the hard ones up to the reasoning model."],
	reasoning: ["Reasoning", "A bigger model, used only when the router says the request is hard. Slow, but rarely called."],
	vision: ["The eyes", "A multimodal model. The brain calls it through lookAtImage when the user sends an image."],
	embedding: ["Search by meaning", "Turns memories and documents into vectors, so the agent finds them by meaning, not only by words."],
	memory: ["Memory", "Short-term: the last turns of this conversation. Long-term: facts the agent saves with remember and gets back before answering, even in a new conversation."],
	tools: ["Hands", "Methods of your Java code, annotated with @Tool. The model decides when to call them; you decide which need your approval."],
	mcp: ["MCP server", "Any Model Context Protocol server: its tools become this agent's tools. Run it as a command (stdio) or reach it over HTTP."],
	knowledge: ["Knowledge", "Your documents, cut into chunks. The agent gets searchKnowledge and answers from what it finds."],
	team: ["A teammate", "Another agent, with its own model and tools. This one writes it a task and gets the answer back: delegation."],
};

function what(key) {
	const [title, text] = WHAT[key] || WHAT.core;
	return h("div", { class: "what" }, h("b", {}, title), text);
}

function blank(template = "blank") {
	const t = TEMPLATES[template] || TEMPLATES.blank;
	const chat = (store.overview.models || []).find((m) => m.capabilities.includes("tools"))?.name || "";
	return {
		name: template === "blank" ? "my-agent" : template, description: tr(t.description), instructions: t.instructions, language: "auto",
		models: { chat }, tools: t.tools.filter((x) => store.overview.toolsets.some((s) => s.name === x)),
		confirm: [], memory: { ...t.memory }, mcp: [], knowledge: [], team: [],
		options: { temperature: 0.2, contextWindow: 4096, maxSteps: 8, ...(t.options || {}) },
	};
}

/** Line diff of two YAML texts (longest common subsequence: agents are short). */
export function diffView(a, b) {
	const x = (a || "").split("\n"), y = (b || "").split("\n");
	const n = x.length, m = y.length;
	const L = Array.from({ length: n + 1 }, () => new Int32Array(m + 1));
	for (let i = n - 1; i >= 0; i--) for (let j = m - 1; j >= 0; j--) L[i][j] = x[i] === y[j] ? L[i + 1][j + 1] + 1 : Math.max(L[i + 1][j], L[i][j + 1]);
	const out = h("pre", { class: "yaml diff" });
	let i = 0, j = 0;
	while (i < n || j < m) {
		if (i < n && j < m && x[i] === y[j]) { out.append(h("span", {}, "  " + x[i] + "\n")); i++; j++; }
		else if (j < m && (i >= n || L[i][j + 1] >= L[i + 1][j])) { out.append(h("span", { class: "add" }, "+ " + y[j] + "\n")); j++; }
		else { out.append(h("span", { class: "del" }, "- " + x[i] + "\n")); i++; }
	}
	return out;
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
	let tab = ["export", "versions"].includes(params?.get("tab")) ? params.get("tab") : "settings";

	const titleEl = h("div", { class: "title" });
	const dirtyEl = h("span", { class: "badge" });
	const stepsEl = h("div", { class: "steps" });
	const palette = h("aside", { class: "palette" });
	const inspector = h("aside", { class: "inspector" });
	const canvas = createCanvas({
		editable: true,
		hint: "Drag parts from the left onto the agent",
		onDrop: (item) => { add(item); },
		onSocket: (n) => { step = { brain: "brain", memory: "memory", hands: "tools", team: "team" }[n.region]; renderPalette(); renderSteps(); },
		onSelect: (id) => { selected = id; tab = "settings"; renderInspector(); },
		onRemove: (id) => remove(id),
	});

	const saveBtn = h("button", { need: "editor", class: "btn primary", onclick: save }, icon("save"), "Save");
	const el = h("div", { class: "builder" },
		h("div", { class: "builder-top" },
			h("a", { class: "btn ghost", href: "#/agents", title: "Back to the agents" }, "←"),
			swatch("agent"), h("div", { class: "where" }, h("div", { class: "eyebrow" }, "Agent"), titleEl), dirtyEl, stepsEl,
			h("div", { style: { flex: 1 } }),
			original ? h("button", { need: "editor", class: "btn danger ghost", onclick: del }, icon("trash")) : null,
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
		const lay = agentLayout(list, canvas.el.clientWidth || 1000);
		const lang = LANGUAGES.find(([k]) => k === (spec.language || "auto"));
		const nodes = [{ id: "core", core: true, kind: "agent", label: !lang || lang[0] === "auto" ? tr("agent · answers in each person's language") : tr(`agent · answers in ${lang[1]}`), title: spec.name, x: lay.core.x, y: lay.core.y,
			body: h("div", {}, spec.description || "Describe what it does"), extra: loopStrip() }, ...lay.blocks];
		canvas.setGraph({ nodes, zones: lay.zones, wires: lay.blocks.map((b) => ({ from: b.id, to: "core", dashed: b.socket })) });
		if (selected) canvas.select(selected);
	}

	// ---------- palette ----------
	function item(kind, title, sub, payload, used) {
		const el = h("div", { class: "pal-item" + (used ? " used" : ""), title: "Drag onto the agent, or click to add" },
			swatch(kind), h("div", { class: "txt" }, h("b", {}, title), sub ? h("small", {}, sub) : null), h("span", { class: "grip" }, "⋮⋮"));
		draggable(el, payload, kind);
		el.addEventListener("click", () => add(payload));
		return el;
	}

	function renderPalette() {
		palette.innerHTML = "";
		palette.append(h("div", { class: "eyebrow" }, tr(`Step ${STEPS.findIndex((s) => s[0] === step) + 1} of ${STEPS.length}`)), h("div", { class: "lead" }, STEPS.find((s) => s[0] === step)[1]), h("p", { class: "hint" }, HINTS[step]));
		if (step === "purpose") {
			if (o.agents.some((a) => a.name === "agentsmith")) {
				const ta = h("textarea", { class: "input", rows: 3, placeholder: "e.g. an agent that answers customers about their orders and opens a ticket when it cannot" });
				palette.append(h("div", { class: "smith" }, h("b", {}, "Describe it in one sentence"),
					h("small", { class: "muted" }, "agentsmith picks the model, the tools and the approvals, checks it, and shows it to you before creating."), ta,
					h("button", { class: "btn primary", onclick: () => {
						if (!ta.value.trim()) { ta.focus(); return; }
						sessionStorage.setItem("forja.ask", tr("Create an agent: ") + ta.value.trim());
						location.hash = "#/play/agent/agentsmith";
					} }, icon("spark"), "Build it for me")));
				palette.append(h("h4", { class: "eyebrow" }, "Or start from a template"));
			}
			for (const [key, t] of Object.entries(TEMPLATES)) {
				palette.append(h("div", { class: "pal-item", onclick: () => applyTemplate(key) }, swatch("agent"), h("div", { class: "txt" }, h("b", {}, t.label), h("small", {}, tr(t.description) || "Start from nothing"))));
			}
		}
		if (step === "brain") {
			palette.append(h("h4", { class: "eyebrow" }, "Installed models"));
			const models = o.models.filter((m) => !m.provider).sort((a, b) => a.size - b.size);
			if (!models.length) palette.append(h("p", { class: "hint" }, "No models: run ollama pull qwen2.5:7b"));
			for (const m of models) {
				const caps = m.capabilities.filter((c) => c !== "completion");
				palette.append(item(caps.includes("vision") && !caps.includes("tools") ? "vision" : "model", m.name,
					tr(`${m.parameters || ""} · ${fmtBytes(m.size)} · ${caps.join(", ") || "chat only"}${m.loaded ? " · loaded" : ""}`),
					{ type: "model", name: m.name, caps }, Object.values(spec.models).includes(m.name)));
			}
			const paid = o.models.filter((m) => m.provider);
			palette.append(h("h4", { class: "eyebrow" }, "Paid models (your key)"));
			if (!paid.length) palette.append(h("a", { class: "btn", href: "#/models/hosted" }, icon("key"), "Connect a paid model"));
			for (const m of paid) {
				palette.append(item("model", m.name, tr(`${m.provider} · pay per use · tools`), { type: "model", name: m.name, caps: m.capabilities }, Object.values(spec.models).includes(m.name)));
			}
		}
		if (step === "memory") {
			palette.append(item("memory", "Long-term memory", "remember and recall facts across conversations", { type: "memory" }, spec.memory.longTerm));
			palette.append(h("p", { class: "hint", style: { marginTop: "10px" } }, "Short-term memory is always on: tune its window on the bench."));
		}
		if (step === "tools") {
			palette.append(h("h4", { class: "eyebrow" }, "Toolsets in this app"));
			for (const t of o.toolsets) palette.append(item("tools", t.name, (t.source === "http" ? "HTTP · " : "") + (t.description || t.tools.map((x) => x.name).join(", ")), { type: "tools", name: t.name }, spec.tools.includes(t.name)));
			palette.append(h("a", { class: "btn", href: "#/tool/new", style: { marginTop: "6px" } }, icon("plus"), "Create a tool"));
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

	// ---------- limits, schema, Crivo recommendation ----------
	const spendEl = h("span");
	const recoEl = h("div", { class: "reco" });

	function schemaInput() {
		const ta = h("textarea", { class: "input yaml", rows: 7, spellcheck: "false", placeholder: '{ "type": "object", "required": ["total"], "properties": { "total": { "type": "number" } } }' },
			spec.options.output ? JSON.stringify(spec.options.output, null, 2) : "");
		ta.addEventListener("input", () => {
			const v = ta.value.trim();
			if (!v) { spec.options.output = null; ta.style.borderColor = ""; dirty = true; renderTop(); return; }
			try {
				const parsed = JSON.parse(v);
				if (typeof parsed !== "object" || Array.isArray(parsed)) throw new Error();
				spec.options.output = parsed; ta.style.borderColor = ""; dirty = true; renderTop();
			}
			catch { ta.style.borderColor = "var(--bad)"; }
		});
		return ta;
	}

	async function loadSide() {
		spendEl.textContent = tr("Paid models only. Ollama is free.");
		recoEl.innerHTML = "";
		if (!original) return;
		const enc = encodeURIComponent(original);
		try {
			const s = await api.get(`/agents/${enc}/spend`);
			if (s.spentThisMonth > 0 || s.monthlyBudgetUsd) spendEl.textContent = tr(`Spent this month: US$ ${s.spentThisMonth.toFixed(2)}`) + (s.monthlyBudgetUsd ? tr(` of US$ ${s.monthlyBudgetUsd.toFixed(2)}`) : "");
		}
		catch { /* older server */ }
		try {
			const r = await api.get(`/crivo/${enc}/recommendation`);
			recoEl.append(h("h4", { class: "eyebrow", style: { margin: "18px 0 10px" } }, "Which model to use"));
			if (!r.recommended) {
				recoEl.append(h("p", { class: "muted small" }, tr(`No model passed ${r.threshold}% of this agent's Crivo cases yet. Run the Crivo with a few models: Forja then recommends the smallest one that passes.`)),
					h("a", { class: "btn", href: `#/crivo/${enc}` }, icon("crivo"), "Run the Crivo"));
				return;
			}
			const m = r.recommended;
			const same = m.model === spec.models.chat;
			recoEl.append(h("div", { class: "reco-card" + (same ? " same" : "") },
				h("span", { class: "badge loaded" }, tr(`${m.passRate}% passed`)),
				h("div", {}, h("b", { class: "mono" }, m.model), h("small", { class: "muted" }, tr(` · smallest of ${m.compared} models that passes the Crivo`))),
				same ? h("small", {}, tr("It is already the brain.")) : h("button", { class: "btn", onclick: () => { spec.models.chat = m.model; changed(); toast(tr(`${m.model} → chat`)); } }, "Use it")));
		}
		catch { /* no Crivo */ }
	}

	// ---------- versions ----------
	async function renderVersions(body) {
		if (!original) { body.append(h("p", { class: "muted" }, "Save the agent first.")); return; }
		const enc = encodeURIComponent(original);
		body.append(h("div", { class: "what" }, h("b", {}, "Draft and production"),
			tr("Every save is a version. The Studio and the Crivo use the draft; the API, the apps and the triggers use the published version. Nothing published yet? Everyone uses the draft.")));
		const list = h("div", { class: "versions" });
		const view = h("div");
		body.append(h("div", { class: "row", style: { gap: "8px", margin: "10px 0" } },
			h("button", { need: "admin", class: "btn primary", onclick: () => publish(null) }, icon("approve"), "Publish the draft"),
			h("button", { need: "admin", class: "btn ghost", onclick: unpublish }, "Unpublish")), list, view);
		let versions = [];
		try { versions = await api.get(`/agents/${enc}/versions`); }
		catch (e) { list.append(h("p", { class: "muted" }, e.message)); return; }
		if (!versions.length) list.append(h("p", { class: "muted small" }, "No versions yet: save once."));
		const latest = versions[0]?.version;
		for (const v of versions) {
			list.append(h("div", { class: "version" + (v.published ? " pub" : "") },
				h("b", { class: "mono" }, "v" + v.version),
				v.published ? h("span", { class: "badge loaded" }, "published") : v.version === latest ? h("span", { class: "badge" }, "draft") : null,
				h("small", { class: "muted" }, new Date(v.savedAt).toLocaleString()),
				v.note ? h("small", {}, v.note) : null,
				h("span", { style: { flex: 1 } }),
				h("button", { class: "btn ghost small", onclick: () => show(v.version) }, "Changes"),
				v.published ? null : h("button", { need: "admin", class: "btn ghost small", onclick: () => publish(v.version) }, "Publish"),
				v.version === latest ? null : h("button", { need: "editor", class: "btn ghost small", onclick: () => restore(v.version) }, "Restore")));
		}
		async function show(n) {
			const cur = await api.get(`/agents/${enc}/versions/${n}`);
			const prev = versions.find((x) => x.version < n);
			const before = prev ? (await api.get(`/agents/${enc}/versions/${prev.version}`)).yaml : "";
			view.replaceChildren(h("h4", { class: "eyebrow", style: { margin: "14px 0 8px" } }, prev ? tr(`v${prev.version} → v${n}`) : tr(`v${n}`)), diffView(before, cur.yaml));
		}
		async function publish(n) {
			const note = prompt(tr("A note for this version (optional):"), "") ?? null;
			if (note === null) return;
			try {
				const r = await api.post(`/agents/${enc}/publish`, { version: n, note });
				const best = (r.crivo || []).map((x) => x.cases ? x.passed / x.cases : 0).reduce((a, b) => Math.max(a, b), 0);
				if (!(r.crivo || []).length) toast(tr(`v${r.version} published, without going through the Crivo: run it to know it works.`), true);
				else if (best < 0.8) toast(tr(`v${r.version} published, but its best Crivo score is ${Math.round(best * 100)}%.`), true);
				else toast(tr(`v${r.version} published`));
				renderInspector();
			}
			catch (e) { toast(e.message, true); }
		}
		async function unpublish() {
			await api.post(`/agents/${enc}/unpublish`, {});
			toast(tr("Unpublished: everyone uses the draft."));
			renderInspector();
		}
		async function restore(n) {
			if (!confirm(tr(`Bring back v${n}? It becomes a new draft; nothing is lost.`))) return;
			await api.post(`/agents/${enc}/versions/${n}/restore`, {});
			const r = await api.get(`/agents/${enc}`);
			spec = r.spec; normalize(spec); dirty = false;
			toast(tr(`v${n} restored as the draft`));
			render();
			tab = "versions"; renderInspector();
		}
	}

	function renderInspector() {
		inspector.innerHTML = "";
		inspector.append(h("div", { class: "tabs" },
			h("button", { class: tab === "settings" ? "on" : "", onclick: () => { tab = "settings"; renderInspector(); } }, "Settings"),
			h("button", { class: tab === "yaml" ? "on" : "", onclick: () => { tab = "yaml"; renderInspector(); } }, "YAML"),
			h("button", { class: tab === "versions" ? "on" : "", onclick: () => { tab = "versions"; renderInspector(); } }, "Versions"),
			h("button", { class: tab === "export" ? "on" : "", onclick: () => { tab = "export"; renderInspector(); } }, "Take it anywhere")));
		const body = h("div", { class: "body" });
		inspector.append(body);
		if (tab === "export") { renderExport(body); return; }
		if (tab === "versions") { renderVersions(body); return; }
		if (tab === "yaml") {
			const pre = h("pre", { class: "yaml" }, "…");
			const lines = h("span", { class: "lines" }, "–");
			body.append(h("div", { class: "row", style: { alignItems: "baseline", marginBottom: "10px" } }, lines, h("span", { class: "muted" }, "lines: that is the whole agent.")), pre,
				h("p", { class: "muted small" }, tr(`Saved as agents/${spec.name}.yaml. Commit it, review it, share it.`)));
			preview(pre, lines);
			return;
		}
		const [kind, key] = (selected || "core").split(":");
		body.append(what(kind === "model" ? key : kind === "core" || !selected ? "core" : kind));
		if (kind === "core" || !selected) {
			body.append(
				field("Name", text(spec.name, (v) => { spec.name = v.toLowerCase().replace(/[^a-z0-9-]/g, "-"); })),
				field("What it does", text(spec.description, (v) => { spec.description = v; })),
				field("Answers in", h("select", { class: "input", onchange: (e) => { spec.language = e.target.value; changed(); } },
					LANGUAGES.map(([k, label]) => h("option", { value: k, selected: (spec.language || "auto") === k ? "selected" : null }, label))),
					"Auto answers each person in the language they write in. Pick one to always answer in it, whatever the instructions are written in."),
				field("Instructions", h("textarea", { class: "input", rows: 9, oninput: (e) => { spec.instructions = e.target.value; dirty = true; renderTop(); } }, spec.instructions || "")),
				h("div", { class: "templates" }, Object.entries(TEMPLATES).filter(([k]) => k !== "blank").map(([k, t]) => h("button", { class: "btn", onclick: () => applyTemplate(k) }, t.label))),
				h("h4", { class: "eyebrow", style: { margin: "18px 0 10px" } }, "Generation"),
				field("Temperature", text(spec.options.temperature, (v) => { spec.options.temperature = parseFloat(v) || 0; }, { type: "number", step: "0.1", min: "0", max: "2" }), "Low is better for tools."),
				field("Context window", text(spec.options.contextWindow, (v) => { spec.options.contextWindow = parseInt(v) || 4096; }, { type: "number", step: "1024" }), "Keep it equal for agents sharing a model: Ollama reloads the model when it changes."),
				field("Max steps", text(spec.options.maxSteps, (v) => { spec.options.maxSteps = parseInt(v) || 8; }, { type: "number", min: "1", max: "30" }), "Model calls per answer before it must reply."),
				field("Must use", text((spec.options.mustUse || []).join(", "), (v) => { spec.options.mustUse = v.split(",").map((x) => x.trim()).filter(Boolean); }, { placeholder: "e.g. runCode" }),
					"Tool functions it has to call before answering (any one of them). If it answers without one, Forja asks again: small models sometimes pretend they used a tool."),
				field("Answer", h("select", { class: "input", onchange: (e) => { spec.options.answer = e.target.value; changed(); } },
					[["text", "Text"], ["code", "Code only"]].map(([k, label]) => h("option", { value: k, selected: (spec.options.answer || "text") === k ? "selected" : null }, label))),
					"Code only: the answer is just the code blocks, with no words around them and without the checks used to prove it."),
				h("h4", { class: "eyebrow", style: { margin: "18px 0 10px" } }, "Limits and fallback"),
				field("Fallback models", text((spec.models.fallback || []).join(", "), (v) => { spec.models.fallback = v.split(",").map((x) => x.trim()).filter(Boolean); }, { placeholder: "e.g. qwen2.5:14b, claude-haiku-4-5", list: "forja-models" }),
					"If the brain fails, times out or keeps breaking the rules, Forja tries the next model in this list."),
				h("datalist", { id: "forja-models" }, o.models.map((m) => h("option", { value: m.name }))),
				field("Time limit (seconds)", text(spec.options.timeoutSeconds, (v) => { spec.options.timeoutSeconds = parseInt(v) || null; }, { type: "number", min: "5", placeholder: "no limit" }),
					"The run stops when it takes longer than this."),
				field("Monthly budget (US$)", text(spec.options.monthlyBudgetUsd, (v) => { spec.options.monthlyBudgetUsd = v === "" ? null : parseFloat(v); }, { type: "number", step: "0.5", min: "0", placeholder: "no limit", "data-focus": "budget" }),
					spendEl),
				h("h4", { class: "eyebrow", style: { margin: "18px 0 10px" } }, "Structured answer"),
				field("JSON schema of the answer", schemaInput(),
					"Optional. With a schema the agent must answer JSON that fits it: Forja checks the answer and asks again when it does not. /ask returns it parsed in data."),
				recoEl,
			);
			loadSide();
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

	async function renderExport(body) {
		if (!original) { body.append(h("p", { class: "muted" }, "Save the agent first.")); return; }
		const enc = encodeURIComponent(original);
		const lang = document.documentElement.lang.startsWith("pt") ? "pt" : "en";
		const base = location.origin + location.pathname.replace(/\/$/, "");
		const curl = `curl -s ${location.origin}/forja/api/agents/${original}/ask \\\n  -H 'Content-Type: application/json' \\\n  -d '{"text": "${tr("Hi! What can you do?")}", "session": "user-1"}'`;
		const java = `String answer = forja.run(\n    AgentRunner.Request.agent("${original}", "user-1", text, List.of(), "my-app"),\n    event -> {}, Duration.ofMinutes(3)).output();`;
		const openai = `from openai import OpenAI
client = OpenAI(base_url="${location.origin}/forja/v1", api_key="forja")
r = client.chat.completions.create(model="${original}", user="user-1",
    messages=[{"role": "user", "content": "${tr("Hi! What can you do?")}"}])
print(r.choices[0].message.content)`;
		const copy = async (text, label) => { await navigator.clipboard.writeText(text).catch(() => null); toast(tr(`${label} copied`)); };
		body.append(what("core"));
		body.firstChild.replaceChildren(h("b", {}, "Take it anywhere"), tr("The agent is a YAML file and a few lines of Java. Download it as a project that runs on its own, call it from any system, or embed it in your code."));
		body.append(h("div", { class: "ways" },
			h("a", { class: "way", href: `api/agents/${enc}/export.zip?lang=${lang}`, download: `${original}.zip` }, swatch("data"), h("div", {}, h("b", {}, "Download as a project"), h("small", {}, "Spring Boot + Docker Compose with Ollama, ready to run")), icon("save")),
			h("button", { class: "way", onclick: () => copy(curl, "curl") }, swatch("mcp"), h("div", {}, h("b", {}, "Call it over HTTP"), h("small", {}, "POST /ask from any language, n8n, a bot…")), icon("clip")),
			h("button", { class: "way", onclick: () => copy(openai, "OpenAI") }, swatch("model"), h("div", {}, h("b", {}, "Use it as an OpenAI model"), h("small", {}, "any OpenAI client, LibreChat, Open WebUI, n8n…")), icon("clip")),
			h("button", { class: "way", onclick: () => copy(java, "Java") }, swatch("tools"), h("div", {}, h("b", {}, "Use it in Java"), h("small", {}, "inject AgentRunner and call run")), icon("clip")),
			h("button", { class: "way", onclick: () => copy(lastYaml || "", "YAML") }, swatch("knowledge"), h("div", {}, h("b", {}, "Share the YAML"), h("small", {}, "paste it into another Forja, or open a pull request")), icon("clip"))));
		body.append(h("h4", { class: "eyebrow", style: { margin: "4px 0 8px" } }, "What the project contains"));
		const list = h("div", { class: "files" });
		const view = h("pre", { class: "yaml" }, "…");
		body.append(list, view);
		try {
			const files = await api.get(`/agents/${enc}/export?lang=${lang}`);
			const names = Object.keys(files);
			const show = (n) => { list.querySelectorAll("button").forEach((b) => b.classList.toggle("on", b.dataset.n === n)); view.textContent = files[n]; };
			names.forEach((n) => list.append(h("button", { "data-n": n, title: n, onclick: () => show(n) }, icon(n.endsWith(".yaml") ? "agent" : n.endsWith(".java") ? "tools" : "data"), h("span", {}, n.replace("src/main/java/app/", "…/app/").replace("src/main/resources/", "…/resources/")), h("small", {}, tr(`${files[n].split("\n").length} lines`)))));
			show(names.find((n) => n.startsWith("agents/")) || names[0]);
			lastYaml = files[`agents/${original}.yaml`];
		}
		catch (e) { view.textContent = e.message; }
	}
	let lastYaml = "";

	function renderSteps() {
		stepsEl.innerHTML = "";
		const done = {
			purpose: !!spec.instructions, brain: !!spec.models.chat, memory: true, tools: spec.tools.length + spec.mcp.length > 0,
			knowledge: spec.knowledge.length > 0, team: spec.team.length > 0, test: !dirty && !!original,
		};
		STEPS.forEach(([k, label], i) => stepsEl.append(i ? h("i") : "", h("button", { class: (k === step ? "on " : "") + (done[k] ? "done" : ""), onclick: () => { step = k; renderPalette(); renderSteps(); } }, h("b", {}, i + 1), label)));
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
		location.hash = "#/agents";
	}

	setTimeout(render, 0);
	// a warning on the workbench sends here to change one field: show it and put the cursor in it
	const focus = params?.get("focus");
	if (focus) setTimeout(() => { const f = el.querySelector(`[data-focus="${focus}"]`); if (f) { f.scrollIntoView({ block: "center" }); f.focus(); f.select?.(); } }, 300);
	return { el };
}
