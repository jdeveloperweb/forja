// The supporting pages: metrics, memory, knowledge, the Crivo, models and data.
import { t as tr } from "../i18n.js";
import { api, stream } from "../api.js";
import { h, icon, swatch, toast, fmtMs, fmtBytes, modal } from "../ui.js";
import { store, refresh } from "../app.js";
import { renderTrace, metaLine } from "../trace.js";
import { replayBox } from "./replay.js";

const enc = encodeURIComponent;

function head(title, ...right) {
	return h("div", { class: "page-head" }, h("h1", {}, title), h("div", { class: "grow" }), ...right);
}

function agentSelect(value, onchange, { all = false } = {}) {
	return h("select", { class: "input", style: { width: "auto" }, onchange: (e) => onchange(e.target.value) },
		all ? h("option", { value: "" }, "All agents") : null,
		store.overview.agents.map((a) => h("option", { value: a.name, selected: a.name === value ? "selected" : null }, a.name)));
}

function when(ms) {
	const d = new Date(ms);
	return d.toLocaleDateString(undefined, { day: "2-digit", month: "short" }) + " " + d.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit" });
}

export async function showRun(id) {
	const r = await api.get(`/runs/${id}`);
	const top = r.run.agent;
	modal(h("div", {},
		h("div", { class: "eyebrow" }, tr(`${r.run.source} · ${when(r.run.startedAt)}`)),
		h("h2", {}, top),
		h("p", { class: "msg you", style: { display: "inline-block" } }, r.run.input),
		h("div", { class: "answer", style: { whiteSpace: "pre-wrap", margin: "10px 0" } }, r.run.output || r.run.error || ""),
		metaLine({ ...r.run, tokensPerSecond: r.run.modelMs ? Math.round(r.run.completionTokens * 10000 / r.run.modelMs) / 10 : 0 }),
		replayBox(id, showRun),
		renderTrace(r.trace, top)));
}

// ---------------------------------------------------------------- metrics
export async function metricsView() {
	await refresh();
	let agent = "", hours = 168;
	const body = h("div");
	const el = h("div", { class: "page" },
		head("Metrics",
			agentSelect(agent, (v) => { agent = v; load(); }, { all: true }),
			h("select", { class: "input", style: { width: "auto" }, onchange: (e) => { hours = +e.target.value; load(); } },
				[[24, "Last 24 h"], [168, "Last 7 days"], [720, "Last 30 days"]].map(([v, l]) => h("option", { value: v, selected: v === hours ? "selected" : null }, l)))),
		h("p", { class: "lesson" }, "Speed on a CPU is about two numbers: how long until the first word (people feel this), and tokens per second (how long the rest takes). Repairs count the times Forja fixed a malformed tool call from the model."),
		body);

	async function load() {
		body.innerHTML = "";
		const [stats, runs, health] = await Promise.all([
			api.get(`/metrics?hours=${hours}${agent ? "&agent=" + enc(agent) : ""}`),
			api.get(`/runs?limit=100${agent ? "&agent=" + enc(agent) : ""}`),
			api.get(`/health/agents?days=${Math.max(1, Math.round(hours / 24))}`).catch(() => ({ agents: [] })),
		]);
		const total = stats.reduce((s, m) => s + m.runs, 0);
		const failed = stats.reduce((s, m) => s + m.failed, 0);
		const best = [...stats].sort((a, b) => b.tokensPerSecond - a.tokensPerSecond)[0];
		const fastest = [...stats].filter((m) => m.ttftP50Ms).sort((a, b) => a.ttftP50Ms - b.ttftP50Ms)[0];
		body.append(h("div", { class: "kpis" },
			kpi(total, "runs"),
			kpi(total ? Math.round(100 * (total - failed) / total) + "%" : "–", "finished well"),
			kpi(fastest ? fmtMs(fastest.ttftP50Ms) : "–", fastest ? tr(`first word · ${fastest.model}`) : "first word"),
			kpi(best ? best.tokensPerSecond.toFixed(1) : "–", best ? tr(`tok/s · ${best.model}`) : "tok/s")));
		if (!stats.length) { body.append(h("div", { class: "empty" }, "No runs yet. ", h("a", { href: "#/play" }, "Try an agent in the Playground"), ".")); return; }
		const maxTps = Math.max(...stats.map((m) => m.tokensPerSecond), 1);
		body.append(h("div", { class: "card" }, h("table", { class: "tbl" },
			h("thead", {}, h("tr", {}, ["Model", "Runs", "Failed", "p50", "p95", "First word", "Tok/s", "Tools / run", "Tool errors", "Repairs / run"].map((c) => h("th", {}, c)))),
			h("tbody", {}, stats.map((m) => h("tr", {},
				h("td", {}, h("b", { class: "mono" }, m.model || "–")),
				h("td", { class: "num" }, m.runs), h("td", { class: "num" }, m.failed),
				h("td", { class: "num" }, fmtMs(m.p50Ms)), h("td", { class: "num" }, fmtMs(m.p95Ms)), h("td", { class: "num" }, fmtMs(m.ttftP50Ms)),
				h("td", {}, h("div", { class: "row", style: { gap: "8px" } }, h("span", { class: "num" }, m.tokensPerSecond.toFixed(1)), h("div", { class: "bar", style: { width: "70px" } }, h("i", { style: { width: (100 * m.tokensPerSecond / maxTps) + "%" } })))),
				h("td", { class: "num" }, m.toolCallsPerRun.toFixed(1)), h("td", { class: "num" }, Math.round(m.toolErrorRate * 100) + "%"),
				h("td", { class: "num" }, m.repairsPerRun.toFixed(2))))))));
		const hs = (health.agents || []).filter((a) => !agent || a.agent === agent);
		if (hs.length) {
			body.append(h("div", { class: "row", style: { margin: "24px 0 8px", alignItems: "baseline" } },
				h("h4", { class: "eyebrow grow" }, "Health of each agent"),
				h("a", { class: "small", href: "api/metrics/prometheus", target: "_blank", title: "Scrape it with Prometheus or an OpenTelemetry collector" }, "Prometheus ↗")),
			h("div", { class: "card" }, h("table", { class: "tbl" },
				h("thead", {}, h("tr", {}, ["Agent", "Runs", "Failed", "p50", "p95", "Repairs / run", "Tool errors", "Spent this month", "Comes from", "Verdict"].map((c) => h("th", {}, c)))),
				h("tbody", {}, hs.map((a) => h("tr", {},
					h("td", {}, h("a", { href: `#/agent/${enc(a.agent)}` }, h("b", {}, a.agent))),
					h("td", { class: "num" }, a.runs),
					h("td", { class: "num" }, Math.round(a.failRate * 100) + "%"),
					h("td", { class: "num" }, fmtMs(a.p50Ms)), h("td", { class: "num" }, fmtMs(a.p95Ms)),
					h("td", { class: "num" }, a.repairsPerRun.toFixed(2)), h("td", { class: "num" }, Math.round(a.toolErrorRate * 100) + "%"),
					h("td", { class: "num" }, a.spentUsd ? "US$ " + a.spentUsd.toFixed(2) : "–"),
					h("td", { class: "small" }, Object.entries(a.bySource || {}).map(([k, v]) => `${k} ${v}`).join(" · ")),
					h("td", { class: "small" }, h("span", { class: a.verdict === "healthy" || a.verdict === "few runs" ? "badge" + (a.verdict === "healthy" ? " ok" : "") : "verdict-warn", title: (a.topErrors || []).map((e) => `${e.count}× ${e.error}`).join("\n") }, tr(a.verdict)))))))));
		}
		body.append(h("h4", { class: "eyebrow", style: { margin: "24px 0 8px" } }, "Recent runs"),
			h("div", { class: "card" }, h("table", { class: "tbl" },
				h("thead", {}, h("tr", {}, ["When", "Agent", "Model", "Asked", "Took", "First word", "Tools", "Status"].map((c) => h("th", {}, c)))),
				h("tbody", {}, runs.map((r) => h("tr", { class: "click", onclick: () => showRun(r.id) },
					h("td", { class: "small" }, when(r.startedAt)), h("td", {}, r.agent), h("td", { class: "mono small" }, r.model || ""),
					h("td", { class: "small" }, (r.input || "").slice(0, 70)),
					h("td", { class: "num" }, fmtMs(r.durationMs)), h("td", { class: "num" }, r.ttftMs ? fmtMs(r.ttftMs) : "–"),
					h("td", { class: "num" }, r.toolCalls + (r.repairs ? tr(` · ${r.repairs}🔧`) : "")),
					h("td", {}, h("span", { class: "badge" + (r.status === "completed" ? "" : " loaded") }, r.status))))))));
	}
	load().catch((e) => toast(e.message, true));
	return { el };
}

function kpi(value, label) {
	return h("div", { class: "card kpi" }, h("b", {}, value), h("span", {}, label));
}

// ---------------------------------------------------------------- memory
export async function memoryView(name) {
	await refresh();
	const agents = store.overview.agents;
	const agent = name || agents.find((a) => a.memory?.longTerm !== false)?.name || agents[0]?.name;
	if (!agent) return h("div", { class: "page" }, head("Memory"), h("div", { class: "empty" }, "Create an agent first."));
	const spec = agents.find((a) => a.name === agent);
	const list = h("div", { class: "card" });
	const text = h("input", { class: "input", placeholder: "A fact the agent should know, e.g. I take my coffee black" });
	const el = h("div", { class: "page" },
		head("Memory", agentSelect(agent, (v) => (location.hash = `#/memory/${enc(v)}`))),
		h("p", { class: "lesson" }, "Long-term memory is a list of facts the agent saved with remember. Before each answer, the closest ones are recalled and given to the model. Edit or remove anything here: it is just rows in SQLite."),
		spec?.memory?.longTerm === false ? h("p", { class: "muted" }, tr(`${agent} has long-term memory turned off. Turn it on in the Memory step of the builder.`)) : null,
		h("div", { class: "row", style: { marginBottom: "12px" } }, text,
			h("button", { need: "editor", class: "btn primary", onclick: add }, icon("plus"), "Add"),
			h("button", { need: "admin", class: "btn danger ghost", onclick: clear }, icon("trash"), "Forget all")),
		list);
	text.addEventListener("keydown", (e) => e.key === "Enter" && add());

	async function load() {
		const items = await api.get(`/agents/${enc(agent)}/memories`);
		list.innerHTML = "";
		if (!items.length) list.append(h("div", { class: "empty" }, tr(`${agent} remembers nothing yet. Tell it something about you in the Playground, or add it here.`)));
		for (const m of items) {
			const box = h("div", { contenteditable: "true", class: "grow", style: { outline: "none" } }, m.text);
			box.addEventListener("blur", async () => { if (box.textContent.trim() !== m.text) { await api.put(`/memories/${m.id}`, { text: box.textContent.trim() }); toast("Saved"); } });
			list.append(h("div", { class: "list-item" }, swatch("memory"), h("div", { class: "grow" }, box, h("small", { class: "muted" }, tr(`${m.source || ""} · ${when(m.createdAt)}`))),
				h("button", { class: "btn ghost", title: "Forget", onclick: async () => { await api.del(`/memories/${m.id}`); load(); } }, icon("x"))));
		}
	}
	async function add() {
		if (!text.value.trim()) return;
		await api.post(`/agents/${enc(agent)}/memories`, { text: text.value.trim() });
		text.value = "";
		load();
	}
	async function clear() {
		if (!confirm(tr(`Forget everything ${agent} remembers?`))) return;
		await api.del(`/data/memories?agent=${enc(agent)}`);
		load();
	}
	load().catch((e) => toast(e.message, true));
	return { el };
}

// ---------------------------------------------------------------- knowledge
export async function knowledgeView(name) {
	await refresh();
	const bases = store.overview.knowledge;
	let base = name || bases[0]?.name || "";
	const docs = h("div", { class: "card" });
	const hits = h("div");
	const status = h("div", { class: "small muted" });
	const nameInput = h("input", { class: "input", placeholder: "new-base", value: base ? "" : "handbook" });
	const fileInput = h("input", { type: "file", multiple: true, accept: ".txt,.md,.markdown,.csv,.json,.yaml,.yml,.html,.xml,.log", style: { display: "none" } });
	const drop = h("div", { class: "dropzone", onclick: () => fileInput.click() }, icon("knowledge"), h("div", {}, h("b", {}, "Drop text files here"), " or click to choose. Markdown, text, CSV, JSON…"));
	const paste = h("textarea", { class: "input", rows: 4, placeholder: "…or paste a text here" });
	const pasteName = h("input", { class: "input", placeholder: "document name", style: { width: "200px" } });
	const q = h("input", { class: "input", placeholder: "Ask the base something, the way an agent would" });

	const el = h("div", { class: "page" },
		head("Knowledge",
			bases.length ? h("select", { class: "input", style: { width: "auto" }, onchange: (e) => (location.hash = `#/knowledge/${enc(e.target.value)}`) },
				bases.map((b) => h("option", { value: b.name, selected: b.name === base ? "selected" : null }, tr(`${b.name} · ${b.documents} docs`)))) : null,
			nameInput, h("button", { class: "btn", onclick: () => { const v = nameInput.value.trim().toLowerCase().replace(/[^a-z0-9-]/g, "-"); if (v) location.hash = `#/knowledge/${enc(v)}`; } }, icon("plus"), "New base")),
		h("p", { class: "lesson" }, tr(`Documents are cut into chunks${store.overview.embeddingModel ? ` and embedded with ${store.overview.embeddingModel}` : ""}. An agent with this base attached gets a searchKnowledge tool and decides when to use it. Without an embedding model installed, search falls back to keywords.`)),
		base ? h("div", { class: "split" },
			h("div", {}, h("h4", { class: "eyebrow" }, tr(`Add to ${base}`)), drop, fileInput,
				h("div", { style: { marginTop: "10px", display: "grid", gap: "8px" } }, paste, h("div", { class: "row" }, pasteName, h("button", { class: "btn primary", onclick: () => ingest(pasteName.value || "pasted", paste.value).then(() => { paste.value = ""; }) }, icon("plus"), "Add text"))),
				status, h("h4", { class: "eyebrow", style: { marginTop: "18px" } }, "Documents"), docs),
			h("div", {}, h("h4", { class: "eyebrow" }, "Try a search"), h("div", { class: "row" }, q, h("button", { class: "btn", onclick: search }, "Search")), hits))
			: h("div", { class: "empty" }, "No knowledge bases yet. Name one above and drop your documents in."));

	drop.addEventListener("dragover", (e) => { e.preventDefault(); drop.classList.add("drop"); });
	drop.addEventListener("dragleave", () => drop.classList.remove("drop"));
	drop.addEventListener("drop", (e) => { e.preventDefault(); drop.classList.remove("drop"); files(e.dataTransfer.files); });
	fileInput.addEventListener("change", () => files(fileInput.files));
	q.addEventListener("keydown", (e) => e.key === "Enter" && search());

	async function files(list) {
		for (const f of list) await ingest(f.name, await f.text());
	}
	async function ingest(document, text) {
		if (!text.trim()) return;
		status.textContent = tr(`Reading ${document}…`);
		try {
			const r = await api.post(`/knowledge/${enc(base)}`, { document, text });
			status.textContent = tr(`${document}: ${r.chunks} chunks in ${fmtMs(r.ms)}${r.embedded ? "" : " (keywords only: no embedding model)"}`);
			load();
		}
		catch (e) { status.textContent = tr(""); toast(e.message, true); }
	}
	async function load() {
		const items = await api.get(`/knowledge/${enc(base)}`);
		docs.innerHTML = "";
		if (!items.length) docs.append(h("div", { class: "empty" }, "Empty. Drop a file to start."));
		for (const d of items) docs.append(h("div", { class: "list-item" }, swatch("knowledge"),
			h("div", { class: "grow" }, h("b", {}, d.name), h("div", { class: "small muted" }, tr(`${d.chunks} chunks · ${Math.round(d.characters / 1000)}k chars · ${when(d.createdAt)}`))),
			h("button", { class: "btn ghost", title: "Remove", onclick: async () => { await api.del(`/knowledge/${enc(base)}/${enc(d.name)}`); load(); } }, icon("x"))));
	}
	async function search() {
		if (!q.value.trim()) return;
		const r = await api.get(`/knowledge/${enc(base)}/search?q=${enc(q.value)}`);
		hits.innerHTML = "";
		if (!r.length) hits.append(h("div", { class: "empty" }, "Nothing close enough."));
		for (const x of r) hits.append(h("div", { class: "card pad", style: { marginTop: "8px" } },
			h("div", { class: "small muted mono" }, tr(`${x.document} #${x.chunk} · score ${x.score.toFixed(2)}`)),
			h("div", { style: { whiteSpace: "pre-wrap", fontSize: "13px", marginTop: "4px" } }, x.text)));
	}
	if (base) load().catch(() => null);
	return { el };
}

// ---------------------------------------------------------------- crivo
export async function crivoView(name) {
	await refresh();
	const o = store.overview;
	const agent = name || o.agents[0]?.name;
	if (!agent) return h("div", { class: "page" }, head("Crivo"), h("div", { class: "empty" }, "Create an agent first."));
	const data = await api.get(`/crivo/${enc(agent)}`);
	const spec = o.agents.find((a) => a.name === agent);
	const toolModels = o.models.filter((m) => m.capabilities.includes("tools"));
	const chosen = new Set([spec?.models.chat].filter(Boolean));
	const yaml = h("textarea", { class: "input yaml", rows: 18, spellcheck: "false", style: { fontFamily: "var(--mono)", fontSize: "12.5px" } }, data.yaml || "");
	const board = h("div");
	const live = h("div", { class: "trace", style: { maxHeight: "340px", overflow: "auto" } });
	const runBtn = h("button", { need: "editor", class: "btn primary", onclick: run }, icon("crivo"), "Run the Crivo");
	let controller = null;
	const hashParams = new URLSearchParams(location.hash.split("?")[1] || "");
	const suggest = suggestionsBox(agent, async () => { yaml.value = (await api.get(`/crivo/${enc(agent)}`)).yaml || ""; });

	const el = h("div", { class: "page" },
		head("Crivo", agentSelect(agent, (v) => (location.hash = `#/crivo/${enc(v)}`))),
		h("p", { class: "lesson" }, "The Crivo is a sieve: the same test cases, run against each model you pick, scored on whether it called the right tools with the right arguments and answered what was expected. Use it to choose the smallest model that does the job, and to check a change before it goes to production."),
		suggest.el,
		h("div", { class: "split" },
			h("div", {},
				h("h4", { class: "eyebrow" }, "Models to put through"),
				h("div", { class: "card pad", style: { display: "grid", gap: "6px" } },
					toolModels.length ? toolModels.map((m) => h("label", { class: "toggle" },
						h("input", { type: "checkbox", checked: chosen.has(m.name) ? "checked" : null, onchange: (e) => (e.target.checked ? chosen.add(m.name) : chosen.delete(m.name)) }),
						h("span", { class: "mono" }, m.name), h("span", { class: "muted small" }, tr(` ${m.parameters || ""} ${m.loaded ? "· loaded" : ""}`))))
						: h("div", { class: "muted" }, "No installed model supports tools.")),
				h("p", { class: "small muted" }, "Each model is loaded in turn: on a CPU server the first case of a model includes its load time, reported separately."),
				h("div", { class: "row", style: { margin: "10px 0" } }, runBtn),
				live,
				h("h4", { class: "eyebrow", style: { marginTop: "18px" } }, "Leaderboard"), board),
			h("div", {},
				h("h4", { class: "eyebrow" }, "Test cases (YAML)"), yaml,
				h("div", { class: "row", style: { marginTop: "8px" } },
					h("button", { need: "editor", class: "btn", onclick: async () => { try { await api.put(`/crivo/${enc(agent)}`, { yaml: yaml.value }); toast("Saved"); } catch (e) { toast(e.message, true); } } }, icon("save"), "Save cases"),
					h("span", { class: "small muted" }, "Tip: in the Playground, “Make it a test” turns a conversation into a case.")),
				crivoGuide(agent))));

	function renderBoard(rows) {
		board.innerHTML = "";
		if (!rows.length) { board.append(h("div", { class: "empty" }, "No results yet.")); return; }
		board.append(h("div", { class: "card" }, h("table", { class: "tbl" },
			h("thead", {}, h("tr", {}, ["Model", "Score", "Passed", "Avg", "First word", "Repairs"].map((c) => h("th", {}, c)))),
			h("tbody", {}, rows.map((r, i) => h("tr", { class: "click", onclick: () => cases(r.model) },
				h("td", {}, i === 0 ? h("span", { style: { color: "var(--ember)" } }, icon("fire")) : null, " ", h("b", { class: "mono" }, r.model)),
				h("td", {}, h("div", { class: "row", style: { gap: "8px" } }, h("b", { class: "num" }, r.score), h("div", { class: "bar" + (i === 0 ? " hot" : ""), style: { width: "80px" } }, h("i", { style: { width: r.score + "%" } })))),
				h("td", { class: "num" }, tr(`${r.passed}/${r.cases}`)), h("td", { class: "num" }, fmtMs(r.avgMs)), h("td", { class: "num" }, fmtMs(r.ttftMs)), h("td", { class: "num" }, r.repairs)))))));
	}

	async function cases(model) {
		const rows = await api.get(`/crivo/${enc(agent)}/${enc(model)}`);
		modal(h("div", {}, h("h2", {}, model),
			h("table", { class: "tbl" }, h("thead", {}, h("tr", {}, ["Case", "Score", "Took", "Notes"].map((c) => h("th", {}, c)))),
				h("tbody", {}, rows.map((c) => h("tr", { class: "click", onclick: () => showRun(c.runId) },
					h("td", {}, (c.passed ? "✓ " : "✗ ") + c.case), h("td", { class: "num" }, c.score), h("td", { class: "num" }, fmtMs(c.durationMs)), h("td", { class: "small" }, c.notes || "")))))));
	}

	async function run() {
		if (controller) { controller.abort(); return; }
		if (!chosen.size) { toast("Pick at least one model", true); return; }
		live.innerHTML = "";
		controller = new AbortController();
		runBtn.replaceChildren(icon("stop"), "Stop");
		const line = (t, txt, cls = "") => { live.append(h("div", { class: "ev " + cls }, h("span", { class: "t" }, fmtMs(t)), h("span"), h("div", { class: "w" }, txt))); live.scrollTop = live.scrollHeight; };
		try {
			await stream(`/crivo/${enc(agent)}/run`, { models: [...chosen] }, (e) => {
				const d = e.data || {};
				if (e.type === "crivo.model") line(e.t, [h("b", {}, d.model), tr(` loaded in ${fmtMs(d.loadMs)}, ${d.cases} cases`)]);
				if (e.type === "crivo.case") line(e.t, [tr(`${d.passed ? "✓" : "✗"} ${d.case} `), h("small", {}, tr(`${d.score} pts · ${fmtMs(d.durationMs)}${d.notes?.length ? " · " + d.notes.join("; ") : ""}`))], d.passed ? "" : "repair");
				if (e.type === "crivo.result") line(e.t, [h("b", {}, tr(`${d.model}: ${d.score}`)), tr(` · ${d.passed}/${d.cases} passed · ${d.tokensPerSecond} tok/s`), " ", h("span", { class: "crivo-verdict " + (d.ok ? "ok" : "no") }, d.ok ? "approved" : "not approved")], d.ok ? "" : "repair");
				if (e.type === "crivo.done" && d.error) line(e.t, d.error, "fail");
			}, controller.signal);
		}
		catch (e) { if (e.name !== "AbortError") toast(e.message, true); }
		finally {
			controller = null;
			runBtn.replaceChildren(icon("crivo"), "Run the Crivo");
			renderBoard((await api.get(`/crivo/${enc(agent)}`)).leaderboard);
		}
	}

	renderBoard(data.leaderboard || []);
	suggest.load().then(() => { if (hashParams.get("suggest")) suggest.el.scrollIntoView({ block: "start" }); });
	// "Run the Crivo" from a warning on the workbench: start at once with the agent's own model
	if (hashParams.get("run") && chosen.size) setTimeout(() => { if (el.isConnected && !controller) run(); }, 0);
	return { el, cleanup: () => controller?.abort() };
}

const SUGGEST_REASONS = { failed: "failed", declined: "declined by you", corrected: "you corrected it", reasked: "asked again", repaired: "Forja stepped in" };

/**
 * Real conversations that went wrong, offered as cases: accept with one click, edit first, or
 * dismiss for good. {@code onAdded} reads the case file again.
 */
function suggestionsBox(agent, onAdded) {
	const el = h("section", { class: "card sg-box hidden", id: "suggestions" });
	const expectLine = (x) => h("div", { class: "sg-expect" },
		(x.tools || []).map((t) => h("code", {}, t)),
		x.toolsPass ? h("span", {}, "tools must work") : null,
		x.language ? h("span", {}, x.language) : null,
		x.maxSeconds ? h("span", {}, tr(`≤ ${x.maxSeconds} s`)) : null,
		x.judge ? h("span", { class: "sg-judge", title: x.judge }, "judge") : null);

	async function load() {
		let list = [];
		try { list = (await api.get(`/crivo/${enc(agent)}/suggestions`)).suggestions || []; } catch { list = []; }
		el.classList.toggle("hidden", !list.length);
		el.replaceChildren(
			h("header", {}, h("h2", {}, "Suggestions from real conversations"), h("span", { class: "sg-count" }, String(list.length))),
			h("div", { class: "sg-list" }, list.map(row)));
	}

	function row(s) {
		const r = h("div", { class: "sg-row" });
		const act = async (path, body, done) => {
			r.querySelectorAll("button").forEach((b) => (b.disabled = true));
			try { await api.post(`/crivo/${enc(agent)}/suggestions/${s.id}/${path}`, body || {}); toast(tr(done)); await onAdded(); await load(); }
			catch (e) { toast(e.message, true); r.querySelectorAll("button").forEach((b) => (b.disabled = false)); }
		};
		const view = () => r.replaceChildren(
			h("div", { class: "sg-main" },
				h("div", { class: "sg-top" }, h("span", { class: "sg-why " + s.reason }, SUGGEST_REASONS[s.reason] || s.reason),
					h("b", { class: "sg-input", title: s.input }, s.input)),
				s.detail && s.reason !== "reasked" ? h("small", { class: "sg-detail", title: s.detail }, s.detail) : null,
				expectLine(s.expect || {})),
			h("div", { class: "sg-act" },
				h("button", { class: "btn sm primary", onclick: () => act("accept", null, "Case added") }, icon("approve"), "Accept"),
				h("button", { class: "btn sm", onclick: edit }, "Edit"),
				h("button", { class: "btn sm ghost", title: "See the run", onclick: () => showRun(s.runId) }, icon("route")),
				h("button", { class: "btn sm ghost", title: "Dismiss: it will not come back", onclick: () => act("dismiss", null, "Dismissed") }, "✕")));
		function edit() {
			const x = s.expect || {};
			const input = h("textarea", { class: "input", rows: 2 }, s.input);
			const tools = h("input", { class: "input", value: (x.tools || []).join(", "), placeholder: "runCode, addTask" });
			const pass = h("input", { type: "checkbox", checked: x.toolsPass ? "checked" : null });
			const language = h("input", { class: "input", value: x.language || "", placeholder: "pt-BR" });
			const secs = h("input", { class: "input", type: "number", min: "5", value: x.maxSeconds || "" });
			const answer = h("input", { class: "input", value: (x.answer || []).join(" | "), placeholder: "(?i)a word the answer must have" });
			const judge = h("textarea", { class: "input", rows: 2, placeholder: "What a good answer does, in plain words" }, x.judge || "");
			const field = (label, control) => h("label", { class: "sg-field" }, h("span", {}, label), control);
			r.replaceChildren(h("div", { class: "sg-form" },
				field("Question", input),
				h("div", { class: "sg-grid" },
					field("Tools it must call", tools), field("Language", language), field("Max seconds", secs)),
				h("label", { class: "toggle" }, pass, h("span", {}, "The last call of each tool must work")),
				field("The answer must match (regex, | between them)", answer),
				field("Judge", judge),
				h("div", { class: "row" },
					h("button", { class: "btn sm primary", onclick: () => act("accept", {
						input: input.value.trim(),
						expect: {
							tools: tools.value.split(",").map((t) => t.trim()).filter(Boolean),
							toolsPass: pass.checked || null,
							language: language.value.trim() || null,
							maxSeconds: parseInt(secs.value) || null,
							answer: answer.value.split("|").map((t) => t.trim()).filter(Boolean),
							judge: judge.value.trim() || null,
						},
					}, "Case added") }, icon("save"), "Save case"),
					h("button", { class: "btn sm ghost", onclick: view }, "Cancel"))));
			input.focus();
		}
		view();
		return r;
	}

	return { el, load };
}

/** What a case can check, and how to run the Crivo before shipping. */
function crivoGuide(agent) {
	const rows = [
		["tools: [addTask]", "these tools must be called"],
		["notTools: [\"*\"]", "no tool at all (or name the ones it must not call)"],
		["args: { addTask: { title: \"(?i)passport\" } }", "a regex each argument must match"],
		["answer: [\"(?i)passport\"]", "regexes the answer must match"],
		["toolsPass: true", "the last call of each tool worked: no error, its { got, expected } checks right"],
		["language: pt-BR", "the answer is in this language"],
		["maxSeconds: 60", "the answer came in time"],
		["judge: Explains the steps and gives a date.", "a model reads the answer and says whether it does this"],
	];
	const ci = `./forja.sh crivo ${agent}              # Linux/macOS (forja crivo ${agent} on Windows)
./forja.sh crivo ${agent} qwen2.5:7b   # on one model

# from any CI: 200 = approved, 422 = not approved
curl -fsS -X POST -u forja:YOUR_PASSWORD \\
  https://your-server/forja/api/crivo/${agent}/check`;
	return h("details", { class: "card pad crivo-guide" },
		h("summary", {}, h("b", {}, "What a case can check"), h("span", { class: "muted small" }, " · and how to check before production")),
		h("table", { class: "tbl" }, h("tbody", {}, rows.map(([k, v]) => h("tr", {}, h("td", {}, h("code", {}, k)), h("td", { class: "small" }, v))))),
		h("p", { class: "small muted" }, "A case passes with 80 points or more and every check above that it uses. Change the bar with minScore: 90 at the top of the file; judgeModel: picks the model that judges (by default, the one under test)."),
		h("h4", { class: "eyebrow" }, "Before production"),
		h("p", { class: "small" }, "Run it after changing the agent, its model or its tools. It exits with an error when a case fails, so a deploy script or a CI job can stop there."),
		h("pre", { class: "yaml" }, ci));
}

// ---------------------------------------------------------------- models
export async function modelsView() {
	await refresh();
	const o = store.overview;
	const usedBy = (m) => o.agents.filter((a) => Object.values(a.models || {}).includes(m)).map((a) => a.name);
	return h("div", { class: "page" },
		head("Models", h("span", { class: "muted small" }, o.ollama.url)),
		h("p", { class: "lesson" }, "On a server without a GPU, size decides speed: 3B answers in a blink but trips on tools, 7–8B is the sweet spot for an agent, 14B reasons better at a third of the speed. Mix them: a small router, a 7B brain, a big model only for hard questions."),
		!o.ollama.reachable ? h("div", { class: "empty" }, tr(`Ollama is not answering at ${o.ollama.url}.`))
			: h("div", { class: "card" }, h("table", { class: "tbl" },
				h("thead", {}, h("tr", {}, ["Model", "Size", "Params", "Quant", "Can", "In memory", "Used by"].map((c) => h("th", {}, c)))),
				h("tbody", {}, o.models.map((m) => h("tr", {},
					h("td", {}, h("div", { class: "row", style: { gap: "8px" } }, swatch(m.capabilities.includes("vision") ? "vision" : m.capabilities.includes("embedding") ? "knowledge" : "model", 22), h("b", { class: "mono" }, m.name))),
					h("td", { class: "num" }, fmtBytes(m.size)), h("td", { class: "num" }, m.parameters || "–"), h("td", { class: "mono small" }, m.quantization || ""),
					h("td", {}, h("div", { class: "chips" }, m.capabilities.filter((c) => c !== "completion").map((c) => h("span", { class: "badge " + c }, c)))),
					h("td", {}, m.loaded ? h("span", { class: "badge loaded" }, "loaded") : ""),
					h("td", { class: "small" }, usedBy(m.name).join(", ")))))))
		, h("p", { class: "small muted", style: { marginTop: "12px" } }, "Install more with ", h("span", { class: "mono" }, "ollama pull <model>"), ". Models that can use tools are the ones that can be an agent's brain."));
}

// ---------------------------------------------------------------- data
export async function dataView() {
	await refresh();
	let agent = "";
	const out = h("div", { class: "small muted" });
	const item = (kind, title, sub) => h("div", { class: "list-item" }, swatch({ runs: "agent", memories: "memory", knowledge: "knowledge", crivo: "tools" }[kind]),
		h("div", { class: "grow" }, h("b", {}, title), h("div", { class: "small muted" }, sub)),
		h("button", { need: "admin", class: "btn danger", onclick: async () => {
			const scope = kind === "knowledge" ? "all knowledge bases" : agent ? tr(`for ${agent}`) : "for every agent";
			if (!confirm(tr(`Delete ${title.toLowerCase()} ${scope}? This cannot be undone.`))) return;
			const r = await api.del(`/data/${kind}${agent && kind !== "knowledge" ? "?agent=" + enc(agent) : ""}`);
			out.textContent = tr(`Removed ${r.removed} rows.`);
			toast(tr(`Removed ${r.removed}`));
		} }, icon("trash"), "Clear"));
	return h("div", { class: "page" },
		head("Data", agentSelect(agent, (v) => { agent = v; }, { all: true })),
		h("p", { class: "lesson" }, "Everything Forja keeps lives in one SQLite file (data/forja.db) next to your app. Agents and flows are YAML files you can commit. Clear what you do not need."),
		h("div", { class: "card" },
			item("runs", "Run history", "Every run with its full trace: feeds Metrics."),
			item("memories", "Long-term memories", "Facts agents saved with remember."),
			item("knowledge", "Knowledge", "Documents and their chunks."),
			item("crivo", "Crivo results", "Scores of past test runs.")),
		out,
		bundleCard());
}

/**
 * Everything you built in one zip, and back: how work goes from your machine to a server. The
 * import reads the zip first and shows what changes; nothing is written until you confirm.
 */
function bundleCard() {
	const report = h("div");
	const file = h("input", { type: "file", accept: ".zip,application/zip", style: { display: "none" }, onchange: () => { if (file.files[0]) preview(file.files[0]); } });
	const label = { new: "new", changed: "replaces the one here", same: "already the same" };

	async function send(blob, apply) {
		const res = await fetch(`api/bundle?apply=${apply}`, { method: "POST", headers: { "Content-Type": "application/zip", "X-Forja-Studio": "1" }, body: blob });
		const data = await res.json().catch(() => null);
		if (!res.ok) throw new Error((data && data.error) || `${res.status} ${res.statusText}`);
		return data;
	}

	async function preview(blob) { return previewWith((apply) => send(blob, apply)); }

	async function fromUrl(url) {
		if (!url) return;
		return previewWith((apply) => api.post(`/bundle/from-url?apply=${apply}`, { url }));
	}

	async function previewWith(sender) {
		report.replaceChildren(h("div", { class: "muted small" }, "Reading the zip…"));
		try {
			const r = await sender(false);
			const todo = r.items.filter((i) => i.status !== "same" && !i.error);
			const bad = r.items.filter((i) => i.error);
			const go = h("button", { class: "btn primary", disabled: !r.valid || !todo.length ? "disabled" : null, onclick: async () => {
				go.disabled = true;
				try {
					await sender(true);
					toast(tr(`Imported ${todo.length}`));
					report.replaceChildren(h("p", { class: "lesson" }, tr(`Done: ${todo.length} imported. Agents, flows and tools are ready to use; keys were not part of the zip.`)));
					refresh();
				}
				catch (e) { go.disabled = false; toast(e.message, true); }
			} }, icon("save"), todo.length ? tr(`Import ${todo.length}`) : "Nothing to import");
			report.replaceChildren(
				h("table", { class: "tbl" },
					h("thead", {}, h("tr", {}, ["File", "What happens"].map((c) => h("th", {}, c)))),
					h("tbody", {}, r.items.map((i) => h("tr", {},
						h("td", {}, h("code", {}, i.path)),
						h("td", { class: "small" }, i.error ? h("span", { class: "bad-text" }, tr(`cannot import: ${i.error}`)) : label[i.status]))))),
				bad.length ? h("p", { class: "small bad-text" }, "Fix the files marked above and try again: an import is all or nothing.") : null,
				h("div", { class: "row", style: { marginTop: "10px" } }, go, h("button", { class: "btn ghost", onclick: () => report.replaceChildren() }, "Cancel")));
		}
		catch (e) { report.replaceChildren(h("p", { class: "small bad-text" }, e.message)); }
	}

	const urlIn = h("input", { class: "input mono", style: { flex: 1 }, placeholder: "https://github.com/someone/agents/tree/main/support", onkeydown: (e) => { if (e.key === "Enter") fromUrl(urlIn.value.trim()); } });
	const gallery = h("div", { class: "gallery" }, h("small", { class: "muted" }, "Loading the gallery…"));
	api.get("/gallery").then((g) => {
		const items = g.items || [];
		gallery.replaceChildren(...(items.length ? items.map((it) => h("div", { class: "card pad gal-item" },
			h("div", { class: "row" }, swatch("agent"), h("b", { class: "grow" }, it.title || it.name)),
			h("p", { class: "small" }, it.description || ""),
			h("div", { class: "chips" }, (it.tags || []).map((t) => h("span", { class: "chip" }, t))),
			h("button", { class: "btn sm", onclick: () => { urlIn.value = it.url; fromUrl(it.url); report.scrollIntoView({ behavior: "smooth" }); } }, icon("plus"), "See what it brings")))
			: [h("small", { class: "muted" }, "The gallery is empty or out of reach.")]));
	}).catch(() => gallery.replaceChildren(h("small", { class: "muted" }, "The gallery is out of reach.")));
	return h("div", {}, h("div", { class: "card pad bundle-card" },
		h("h4", { class: "eyebrow" }, "Gallery: ready-made agents"),
		h("p", { class: "small" }, "Agents shared by the community, with their tools and Crivo cases. You see what each one brings before anything is written."),
		gallery,
		h("h4", { class: "eyebrow", style: { marginTop: "16px" } }, "Import from a link"),
		h("div", { class: "row" }, urlIn, h("button", { need: "admin", class: "btn", onclick: () => fromUrl(urlIn.value.trim()) }, icon("globe"), "Read")),
		h("p", { class: "small muted" }, "A GitHub repository or folder, a zip, or a single agent YAML or TypeScript tool. From a terminal: ./forja.sh add <link>.")),
	h("div", { class: "card pad bundle-card" },
		h("h4", { class: "eyebrow" }, "Take everything somewhere else"),
		h("p", { class: "small" }, "One zip with every agent, flow, tool (HTTP and TypeScript) and Crivo case. Use it to go from your computer to a server, or to keep a copy. Keys, conversations, memories and history stay here."),
		h("div", { class: "row" },
			h("a", { class: "btn primary", href: "api/bundle.zip", download: "" }, icon("save"), "Export everything"),
			h("button", { need: "admin", class: "btn", onclick: () => { file.value = ""; file.click(); } }, icon("plus"), "Import a zip…"),
			file),
		h("p", { class: "small muted" }, "From a terminal: ./forja.sh export (and ./forja.sh import forja.zip on the server)."),
		report));
}
