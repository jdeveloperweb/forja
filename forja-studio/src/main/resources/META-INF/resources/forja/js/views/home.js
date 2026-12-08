// The workbench: every agent and flow, and where to start a new one.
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

export async function homeView() {
	const o = await refresh();
	const agents = o.agents || [];
	const flows = o.flows || [];
	const go = (hash) => (e) => { e.preventDefault(); e.stopPropagation(); location.hash = hash; };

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

	const [tools, stats, live] = await Promise.all([
		api.get("/tools").catch(() => []),
		api.get("/metrics?hours=24").catch(() => []),
		api.get("/runs/live").catch(() => []),
	]);
	const hosted = (o.models || []).filter((m) => m.provider).length;
	const local = (o.models || []).length - hosted;
	const runs24 = stats.filter((s) => s.model !== "flow").reduce((n, s) => n + s.runs, 0);
	const gauge = (n, label, href, cls) => h(href ? "a" : "div", { class: "gauge" + (cls ? " " + cls : ""), href }, h("b", {}, String(n)), h("span", {}, label));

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
					h("a", { href: `#/play/${r.kind === "flow" ? "flow" : "agent"}/${encodeURIComponent(r.target)}` }, h("i"), r.target, h("small", {}, "running")))) : null),
			h("div", { class: "gauges" },
				gauge(agents.length, tr("agents"), null),
				gauge(flows.length, tr("flows"), null),
				gauge(tools.length, tr("toolsets"), "#/tools"),
				gauge(local + (hosted ? ` + ${hosted}` : ""), hosted ? tr("local + paid models") : tr("local models"), "#/models"),
				gauge(runs24, tr("runs in 24 h"), "#/metrics"),
				gauge(live.length, tr("running now"), "#/play", live.length ? "live" : ""))),
		!o.ollama.reachable ? h("p", { class: "lesson" }, tr(`Ollama is not answering at ${o.ollama.url}. Start it, or set forja.ollama-url.`)) : null,
		h("div", { class: "section-head" }, h("h2", {}, "Agents"), h("span", { class: "count" }, agents.length)),
		h("div", { class: "rack" },
			agents.map((a) => h("a", { class: "card unit", href: `#/agent/${encodeURIComponent(a.name)}` },
				h("div", { class: "top" }, swatch("agent"), h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, a.models.chat), h("h3", {}, a.name))),
				h("p", {}, a.description || "No description yet."),
				anatomy(a),
				h("div", { class: "foot" },
					h("span", { class: "btn ghost" }, "Edit"),
					h("span", { class: "grow" }),
					h("button", { class: "btn", onclick: go(`#/play/agent/${encodeURIComponent(a.name)}`) }, icon("play"), "Try it")))),
			h("a", { class: "card unit new", href: "#/agent/new" }, h("span", { class: "plus" }, icon("plus")), h("h3", {}, "New agent"), h("p", {}, "Start from a template, then snap on a brain, memory, tools and a team."))),
		h("div", { class: "section-head" }, h("h2", {}, "Flows"), h("span", { class: "count" }, flows.length)),
		h("div", { class: "rack" },
			flows.map((f) => h("a", { class: "card unit", href: `#/flow/${encodeURIComponent(f.name)}` },
				h("div", { class: "top" }, swatch("flow"), h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, tr(`${f.steps.length} steps`)), h("h3", {}, f.name))),
				h("p", {}, f.description || "No description yet."),
				h("div", { class: "mini-track" }, f.steps.flatMap((s, i) => [
					i ? h("span", { class: "ln" }) : null,
					h("span", { class: "st" + (s.type === "approve" ? " you" : "") }, h("b", {}, i + 1), s.type === "approve" ? tr("you") : s.type === "parallel" ? (s.agents || []).join(" + ") : s.agent)])),
				h("div", { class: "foot" },
					h("span", { class: "btn ghost" }, "Edit"),
					h("span", { class: "grow" }),
					h("button", { class: "btn", onclick: go(`#/play/flow/${encodeURIComponent(f.name)}`) }, icon("play"), "Run it")))),
			h("a", { class: "card unit new", href: "#/flow/new" }, h("span", { class: "plus" }, icon("flow")), h("h3", {}, "New flow"), h("p", {}, "Line agents up one after the other, side by side, with you approving in the middle."))),
		drop,
	);
	return { el };
}
