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

	const el = h("div", { class: "page" },
		h("div", { class: "page-head" },
			h("div", { class: "grow" },
				h("div", { class: "eyebrow" }, "Workbench"),
				h("h1", {}, "Your agents, on your hardware"),
				h("p", { class: "lede" },
					"An agent is a model that can remember, use tools and hand work to others. Snap those parts together, watch it think step by step, and take it anywhere as one YAML file. Everything runs on the open-weight models of your own Ollama.")),
			h("a", { class: "btn", href: "#/flow/new" }, icon("flow"), "New flow"),
			h("a", { class: "btn primary", href: "#/agent/new" }, icon("plus"), "New agent")),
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
