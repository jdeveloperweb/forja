// The workbench: every agent and flow, and where to start a new one.
import { t as tr } from "../i18n.js";
import { h, icon, swatch } from "../ui.js";
import { store, refresh } from "../app.js";

export async function homeView() {
	const o = await refresh();
	const agents = o.agents || [];
	const flows = o.flows || [];
	const el = h("div", { class: "page" },
		h("div", { class: "page-head" },
			h("div", { class: "grow" },
				h("div", { class: "eyebrow" }, "Workbench"),
				h("h1", {}, "Your agents, on your hardware"),
				h("p", { class: "muted", style: { margin: "6px 0 0", maxWidth: "640px" } },
					"Drag a model, memory and tools onto an agent, test it, and see every step it takes. Chain agents into flows. Everything runs on the open-weight models of your own Ollama.")),
			h("a", { class: "btn", href: "#/flow/new" }, icon("flow"), "New flow"),
			h("a", { class: "btn primary", href: "#/agent/new" }, icon("plus"), "New agent")),
		!o.ollama.reachable ? h("p", { class: "lesson" }, tr(`Ollama is not answering at ${o.ollama.url}. Start it, or set forja.ollama-url.`)) : null,
		h("h4", { class: "eyebrow", style: { margin: "8px 0 10px" } }, tr(`Agents · ${agents.length}`)),
		h("div", { class: "grid-cards" },
			agents.map((a) => h("a", { class: "card tile", href: `#/agent/${encodeURIComponent(a.name)}` },
				h("div", { class: "row" }, swatch("agent"), h("h3", {}, a.name)),
				h("p", {}, a.description || "No description yet."),
				h("div", { class: "chips" },
					h("span", { class: "chip", style: { color: "var(--c-model)" } }, h("i"), a.models.chat),
					a.models.vision ? h("span", { class: "chip", style: { color: "var(--c-vision)" } }, h("i"), a.models.vision) : null,
					...(a.tools || []).map((t) => h("span", { class: "chip", style: { color: "var(--c-tools)" } }, h("i"), t)),
					...(a.team || []).map((t) => h("span", { class: "chip", style: { color: "var(--c-team)" } }, h("i"), t)),
					...(a.mcp || []).map((m) => h("span", { class: "chip", style: { color: "var(--c-mcp)" } }, h("i"), m.name)),
					...(a.knowledge || []).map((k) => h("span", { class: "chip", style: { color: "var(--c-knowledge)" } }, h("i"), k))),
				h("div", { class: "row small" }, h("span", { class: "btn ghost", style: { padding: "2px 0" } }, "Edit"),
					h("span", { class: "btn ghost", style: { padding: "2px 0" }, onclick: (e) => { e.preventDefault(); location.hash = `#/play/agent/${encodeURIComponent(a.name)}`; } }, icon("play"), "Try it")))),
			h("a", { class: "card tile new", href: "#/agent/new" }, icon("plus"), h("h3", {}, "New agent"), h("p", {}, "Start from a template, step by step."))),
		h("h4", { class: "eyebrow", style: { margin: "26px 0 10px" } }, tr(`Flows · ${flows.length}`)),
		h("div", { class: "grid-cards" },
			flows.map((f) => h("a", { class: "card tile", href: `#/flow/${encodeURIComponent(f.name)}` },
				h("div", { class: "row" }, swatch("flow"), h("h3", {}, f.name)),
				h("p", {}, f.description || "No description yet."),
				h("div", { class: "chips" }, f.steps.flatMap((s, i) => [
					i ? h("span", { class: "muted" }, "→") : null,
					h("span", { class: "chip", style: { color: s.type === "approve" ? "var(--muted)" : "var(--ink)" } }, s.type === "approve" ? "✓ you" : s.type === "parallel" ? tr(`⫽ ${s.agents.join(" + ")}`) : s.agent)])),
				h("div", { class: "row small" }, h("span", { class: "btn ghost", style: { padding: "2px 0" } }, "Edit"),
					h("span", { class: "btn ghost", style: { padding: "2px 0" }, onclick: (e) => { e.preventDefault(); location.hash = `#/play/flow/${encodeURIComponent(f.name)}`; } }, icon("play"), "Run it")))),
			h("a", { class: "card tile new", href: "#/flow/new" }, icon("flow"), h("h3", {}, "New flow"), h("p", {}, "Wire agents one after the other, side by side, with you in the loop."))),
	);
	return { el };
}
