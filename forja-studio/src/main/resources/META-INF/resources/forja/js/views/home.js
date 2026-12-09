// The workbench explains what an agent is and how it differs from a flow; the agents and the
// flows each have their own page.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast } from "../ui.js";
import { refresh } from "../app.js";

/** Five bars that show which parts an agent has: its anatomy at a glance. */
function anatomy(a) {
	const parts = [
		["model", "brain", Object.keys(a.models || {}).length],
		["memory", "memory", a.memory?.longTerm === false ? 0 : 1],
		["tools", "hands", (a.tools || []).length + (a.mcp || []).length],
		["knowledge", "docs", (a.knowledge || []).length],
		["team", "team", (a.team || []).length],
	];
	return h("div", { class: "anat", title: "Brain · memory · hands · documents · team" },
		parts.map(([k, label, n]) => h("span", { class: n ? "on" : "", style: { "--k": `var(--c-${k})` } }, n > 1 ? tr(`${label} ${n}`) : label)));
}

const go = (hash, ask) => (e) => {
	e.preventDefault(); e.stopPropagation();
	if (ask) sessionStorage.setItem("forja.ask", tr(ask));
	location.hash = hash;
};

/** What each example agent is good for, and a first message that shows it off. */
export const SHOWCASE = {
	coder: { tag: "writes code", ask: "Write a function that checks whether a Brazilian CPF is valid, and test it with a valid and an invalid one." },
	toolsmith: { tag: "writes tools", ask: "Make a tool that looks up a Brazilian ZIP code (CEP) on viacep.com.br and returns street, city and state." },
	agentsmith: { tag: "creates agents", ask: "Create an agent that converts amounts between currencies with today's rate, and answers in one line." },
	researcher: { tag: "searches the web", ask: "What changed in the latest Java LTS? Cite your sources." },
	assistant: { tag: "general", ask: "What time is it in Tokyo, and how many days until Christmas?" },
	"editor-in-chief": { tag: "leads a team", ask: "Write a short post about why small teams should self-host their AI agents." },
	weatherman: { tag: "calls an API", ask: "Will it rain in Rio de Janeiro tomorrow?" },
};

function agentCard(a, extra = {}) {
	const show = SHOWCASE[a.name];
	const reco = extra.reco?.[a.name];
	const pub = extra.pub?.[a.name];
	return h("a", { class: "card unit", href: `#/agent/${encodeURIComponent(a.name)}` },
		h("div", { class: "top" }, swatch("agent"), h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, a.models.chat), h("h3", {}, a.name)),
			show ? h("span", { class: "tagline" }, show.tag) : null),
		h("p", {}, a.description || "No description yet."),
		anatomy(a),
		h("div", { class: "foot" },
			h("span", { class: "btn ghost" }, "Edit"),
			pub ? h("span", { class: "badge loaded", title: "This version answers the API, the apps and the triggers" }, tr(`v${pub} live`)) : null,
			reco ? h("span", { class: "badge" + (reco.model === a.models.chat ? "" : " hint"), title: tr(`Smallest model that passes ${reco.passRate}% of the Crivo`) }, tr(`Crivo: ${reco.model}`)) : null,
			h("span", { class: "grow" }),
			h("button", { class: "btn", onclick: go(`#/play/agent/${encodeURIComponent(a.name)}`, show?.ask) }, icon("play"), "Try it")));
}

function flowCard(f) {
	return h("a", { class: "card unit", href: `#/flow/${encodeURIComponent(f.name)}` },
		h("div", { class: "top" }, swatch("flow"), h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, tr(`${f.steps.length} steps`)), h("h3", {}, f.name))),
		h("p", {}, f.description || "No description yet."),
		h("div", { class: "mini-track" }, f.steps.flatMap((s, i) => [
			i ? h("span", { class: "ln" }) : null,
			h("span", { class: "st" + (s.type === "approve" ? " you" : "") }, h("b", {}, i + 1), s.type === "approve" ? tr("you") : s.type === "parallel" ? (s.agents || []).join(" + ") : s.agent)])),
		h("div", { class: "foot" },
			h("span", { class: "btn ghost" }, "Edit"),
			h("span", { class: "grow" }),
			h("button", { class: "btn", onclick: go(`#/play/flow/${encodeURIComponent(f.name)}`) }, icon("play"), "Run it")));
}

function pageHead(eyebrow, title, lede, ...right) {
	return h("div", { class: "page-head" },
		h("div", { class: "grow" }, h("div", { class: "eyebrow" }, eyebrow), h("h1", {}, title), h("p", { class: "lede" }, lede)),
		...right);
}

// ================================================================ workbench

/** The agent loop drawn as a ring: think, act, look, around until it knows the answer. */
function loopFigure() {
	const station = (cls, k, title, sub) => h("div", { class: "halt " + cls, style: { "--k": `var(--c-${k})` } }, h("b", {}, title), h("small", {}, sub));
	return h("div", { class: "loop-fig", "aria-hidden": "true" },
		h("div", { class: "end in" }, h("small", {}, "you"), h("b", {}, "ask")),
		h("div", { class: "ring" },
			h("div", { class: "orbit" }, h("i")),
			h("div", { class: "core" }, h("b", {}, "the loop"), h("small", {}, "until it knows")),
			station("s1", "model", "Think", "the model picks the next step"),
			station("s2", "tools", "Act", "calls a tool"),
			station("s3", "memory", "Look", "reads the result")),
		h("div", { class: "end out" }, h("small", {}, "it"), h("b", {}, "answers")));
}

/** Who started a run that is going: the Playground, the Crivo, an app through the API… */
const liveSource = (source) => tr(({ crivo: "running · Crivo", "openai-api": "running · OpenAI API", "anthropic-api": "running · Anthropic API", api: "running · API" })[source] || "running");
const liveInput = (text) => { const t = String(text || "").replace(/\s+/g, " ").trim(); return t.length > 60 ? t.slice(0, 60) + "…" : t; };

export async function homeView() {
	const o = await refresh();
	const agents = o.agents || [];
	const flows = o.flows || [];
	const [tools, stats, live] = await Promise.all([
		api.get("/tools").catch(() => []),
		api.get("/metrics?hours=24").catch(() => []),
		api.get("/runs/live").catch(() => []),
	]);
	const hosted = (o.models || []).filter((m) => m.provider).length;
	const local = (o.models || []).length - hosted;
	const runs24 = stats.filter((s) => s.model !== "flow").reduce((n, s) => n + s.runs, 0);
	const gauge = (n, label, href, cls) => h(href ? "a" : "div", { class: "gauge" + (cls ? " " + cls : ""), href }, h("b", {}, String(n)), h("span", {}, label));
	const coders = agents.filter((a) => ["coder", "toolsmith", "agentsmith"].includes(a.name));

	const parts = [
		["model", "Brain", "the model: local on Ollama, or paid with your key"],
		["memory", "Memory", "remembers the conversation and what it learned about you"],
		["tools", "Hands", "tools: APIs, code, web search, anything you write"],
		["knowledge", "Documents", "your PDFs and pages, searched when it needs them"],
		["team", "Team", "other agents it can hand part of the work to"],
	];
	const talk = [
		["play", "#/play", "Playground", "chat with it and watch every step live"],
		["plug", "#/integrations", "Chat API", "any app made for OpenAI or Anthropic, with the agent as the model"],
		["team", null, "Another agent", "put it on a team: the lead calls it like a tool"],
		["flow", "#/flows", "A flow", "as one step of a pipeline you lined up"],
		["tools", "#/integrations", "HTTP", "its tools can be called directly, without the chat"],
		["save", null, "Its own project", "on its page, Take it: a project with a Dockerfile that runs anywhere"],
	];

	const el = h("div", { class: "page" },
		h("section", { class: "furnace" },
			h("div", {},
				h("div", { class: "eyebrow" }, "Workbench"),
				h("h1", {}, "Forge agents that ", h("em", {}, "do the work")),
				h("p", {},
					"A model that remembers, calls your tools and hands work to others. Snap the parts together, watch every step, run it on your own Ollama or on a paid model with your key, and take it anywhere as one YAML file."),
				h("div", { class: "row" },
					h("a", { class: "btn hot", href: "#/agent/new" }, icon("plus"), "New agent"),
					h("a", { class: "btn", href: "#/flow/new" }, icon("flow"), "New flow"),
					h("a", { class: "btn", href: "#/tool/new" }, icon("tools"), "New tool")),
				live.length ? h("div", { class: "running" }, live.slice(0, 3).map((r) =>
					h("a", { href: r.source === "crivo" ? `#/crivo/${encodeURIComponent(r.target)}` : `#/play/${r.kind === "flow" ? "flow" : "agent"}/${encodeURIComponent(r.target)}`, title: r.input || "" },
						h("i"), r.target, h("span", { class: "run-ask" }, liveInput(r.input)), h("small", {}, liveSource(r.source))))) : null),
			h("div", { class: "gauges" },
				gauge(agents.length, tr("agents"), "#/agents"),
				gauge(flows.length, tr("flows"), "#/flows"),
				gauge(tools.length, tr("toolsets"), "#/tools"),
				gauge(local + (hosted ? ` + ${hosted}` : ""), hosted ? tr("local + paid models") : tr("local models"), "#/models"),
				gauge(runs24, tr("runs in 24 h"), "#/metrics"),
				gauge(live.length, tr("running now"), "#/play", live.length ? "live" : ""))),
		!o.ollama.reachable ? h("p", { class: "lesson" }, tr(`Ollama is not answering at ${o.ollama.url}. Start it, or set forja.ollama-url.`)) : null,

		h("section", { class: "concept card" },
			h("div", { class: "concept-text" },
				h("div", { class: "eyebrow" }, "What is an AI agent?"),
				h("h2", {}, "A model that can ", h("em", {}, "do things"), ", in a loop"),
				h("p", {}, "A chat model only writes text. An agent gets a goal and works on it: it thinks about what it needs, uses a tool, reads what came back, and goes around again until it has the answer. The model decides each step; Forja runs it, keeps the memory and shows you all of it."),
				h("div", { class: "ex-trace" },
					h("div", {}, h("span", { class: "who" }, "you"), "How much is 250 dollars in reais?"),
					h("div", { style: { "--k": "var(--c-model)" } }, h("span", { class: "who" }, "think"), "I need today's rate."),
					h("div", { style: { "--k": "var(--c-tools)" } }, h("span", { class: "who" }, "act"), h("code", {}, "convertCurrency(250, \"USD\")")),
					h("div", { style: { "--k": "var(--c-memory)" } }, h("span", { class: "who" }, "look"), h("code", {}, "{ amount: 1423.22, currency: \"BRL\" }")),
					h("div", { class: "ans" }, h("span", { class: "who" }, "answer"), "250 dollars are about R$ 1,423.22 today."))),
			loopFigure()),

		h("div", { class: "parts" }, parts.map(([k, name, what]) =>
			h("div", { class: "part", style: { "--k": `var(--c-${k})` } }, swatch(k), h("div", {}, h("b", {}, name), h("small", {}, what))))),

		h("div", { class: "section-head" }, h("h2", {}, "Agent or flow?")),
		h("div", { class: "versus" },
			h("a", { class: "card vs", href: "#/agents" },
				h("div", { class: "top" }, swatch("agent"), h("div", {}, h("div", { class: "kind" }, "Agent"), h("h3", {}, "It decides the path"))),
				h("ul", {},
					h("li", {}, "You give it a goal; it picks which tools to use, in what order, and when it is done."),
					h("li", {}, "For work whose steps change with every request: support, research, writing code."),
					h("li", {}, "Example: coder writes the code, runs it, fixes it, and only then answers.")),
				h("span", { class: "more" }, agents.length === 1 ? "See the agent" : tr(`See the ${agents.length} agents`), icon("arrow"))),
			h("a", { class: "card vs", href: "#/flows" },
				h("div", { class: "top" }, swatch("flow"), h("div", {}, h("div", { class: "kind" }, "Flow"), h("h3", {}, "You decide the order"))),
				h("ul", {},
					h("li", {}, "Fixed steps: one agent after the other, several side by side, you approving in the middle."),
					h("li", {}, "For a known process that has to come out the same every time: brief, draft, review."),
					h("li", {}, "Each step is an agent; the flow only says who does what, and when.")),
				h("span", { class: "more" }, flows.length === 1 ? "See the flow" : tr(`See the ${flows.length} flows`), icon("arrow")))),

		coders.length ? [
			h("div", { class: "section-head" }, h("h2", {}, "Agents that build for you"), h("span", { class: "count" }, "code, tools and new agents, checked before they answer")),
			h("div", { class: "rack" }, coders.map(agentCard))] : null,

		h("div", { class: "section-head" }, h("h2", {}, "How to talk to an agent")),
		h("div", { class: "talk" }, talk.map(([ic, href, name, what]) =>
			h(href ? "a" : "div", { class: "way", href }, swatch(ic === "save" ? "data" : ic === "play" ? "agent" : ic === "plug" ? "mcp" : ic),
				h("div", {}, h("b", {}, name), h("small", {}, what)), href ? icon("arrow") : h("span")))),
	);
	return { el };
}

// ================================================================ agents and flows

function dropBar(agents) {
	const drop = h("label", { class: "dropbar" }, icon("knowledge"),
		h("span", {}, "Got an agent from someone? Drop its ", h("code", {}, ".yaml"), " here, or click to pick the file."),
		h("input", { type: "file", accept: ".yaml,.yml", class: "hidden", onchange: (e) => importFiles(e.target.files) }));
	drop.addEventListener("dragover", (e) => { if ([...e.dataTransfer.types].includes("Files")) { e.preventDefault(); drop.classList.add("drop"); } });
	drop.addEventListener("dragleave", () => drop.classList.remove("drop"));
	drop.addEventListener("drop", (e) => { e.preventDefault(); drop.classList.remove("drop"); importFiles(e.dataTransfer.files); });

	async function importFiles(files) {
		for (const f of files) {
			try {
				const spec = await api.post("/agents/parse", { yaml: await f.text() });
				if (agents.some((a) => a.name === spec.name) && !confirm(tr(`Replace the agent ${spec.name}?`))) continue;
				await api.put(`/agents/${encodeURIComponent(spec.name)}`, spec);
				toast(tr(`${spec.name} imported`));
				location.hash = `#/agent/${encodeURIComponent(spec.name)}`;
			}
			catch (err) { toast(tr(`${f.name}: ${err.message}`), true); }
		}
	}
	return drop;
}

export async function agentsView() {
	const o = await refresh();
	const agents = o.agents || [];
	const [reco, pub] = await Promise.all([api.get("/crivo/recommendations").catch(() => ({})), api.get("/agents-published").catch(() => ({}))]);
	return { el: h("div", { class: "page" },
		pageHead("Agents", "Agents", "Each agent is a model with a job: its instructions, its memory, the tools it may use and the team it can call. It decides the steps by itself. Try it in the Playground, then plug it in anywhere.",
			h("a", { class: "btn hot", href: "#/agent/new" }, icon("plus"), "New agent")),
		h("div", { class: "rack" },
			agents.map((a) => agentCard(a, { reco, pub })),
			h("a", { class: "card unit new", href: "#/agent/new" }, h("span", { class: "plus" }, icon("plus")), h("h3", {}, "New agent"), h("p", {}, "Start from a template, then snap on a brain, memory, tools and a team."))),
		dropBar(agents)) };
}

export async function flowsView() {
	const o = await refresh();
	const flows = o.flows || [];
	return { el: h("div", { class: "page" },
		pageHead("Flows", "Flows", "A flow lines agents up in an order you choose: one after the other, several at once, and you approving before it goes on. Use it when the process is known and has to come out the same way every time.",
			h("a", { class: "btn hot", href: "#/flow/new" }, icon("flow"), "New flow")),
		h("div", { class: "rack" },
			flows.map(flowCard),
			h("a", { class: "card unit new", href: "#/flow/new" }, h("span", { class: "plus" }, icon("flow")), h("h3", {}, "New flow"), h("p", {}, "Line agents up one after the other, side by side, with you approving in the middle.")))) };
}
