// The workbench is a panel: what ran, what is running, what waits on you and how each agent is
// doing. The agents and the flows each have their own page.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, fmtMs } from "../ui.js";
import { refresh } from "../app.js";
import { showRun } from "./pages.js";
import { decisionText } from "./users.js";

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
const liveSource = (source) => tr(({ crivo: "Crivo", "openai-api": "OpenAI API", "anthropic-api": "Anthropic API", api: "API", studio: "Playground" })[source] || (String(source || "").startsWith("trigger:") ? "trigger" : source || "–"));
const clip = (text, n = 60) => { const t = String(text || "").replace(/\s+/g, " ").trim(); return t.length > n ? t.slice(0, n) + "…" : t; };

/** "3 min ago" or "in 2 h", short enough for a table cell. */
function rel(ms) {
	const d = ms - Date.now(), a = Math.abs(d) / 60000;
	if (a < 1) return tr("just now");
	const [n, u] = a < 60 ? [Math.round(a), "min"] : a < 1440 ? [Math.round(a / 60), "h"] : [Math.round(a / 1440), "d"];
	return tr(d > 0 ? `in ${n} ${u}` : `${n} ${u} ago`);
}

/** A health verdict, said in one word; the full sentence goes in the tooltip. */
function status(hl) {
	if (!hl || !hl.runs) return h("span", { class: "st-dot idle" }, "no runs");
	const v = hl.verdict;
	const [cls, word] = v === "healthy" ? ["ok", "healthy"] : v === "few runs" ? ["idle", "few runs"]
		: v.startsWith("fails often") ? ["bad", "failing"] : ["warn", v.startsWith("Forja steps in") ? "struggling" : "unstable"];
	return h("span", { class: "st-dot " + cls, title: [tr(v), ...(hl.topErrors || []).map((e) => `${e.count}× ${e.error}`)].join("\n") }, word);
}

/**
 * What needs a look, each with its fix: a call made right here (asked first, in the row itself),
 * a page opened already in the right place, or the run that shows the error.
 */
function advicePanel(items, reload) {
	if (!items.length) return null;
	const row = (it) => {
		const r = h("div", { class: "adv-row " + it.severity });
		const acts = h("div", { class: "adv-act" });
		const idle = () => acts.replaceChildren(...(it.actions || []).map((a, i) => h("button", {
			class: "btn sm" + (i === 0 ? " primary" : " ghost"),
			onclick: (e) => { e.stopPropagation(); act(a); },
		}, tr(a.label))));
		async function act(a) {
			if (a.href) { location.hash = a.href; return; }
			if (a.run) { showRun(a.run); return; }
			const doIt = async () => {
				acts.querySelectorAll("button").forEach((b) => (b.disabled = true));
				try { await api.post(a.url.replace(/^\/forja\/api/, ""), a.body || {}); toast(tr("Done: ") + tr(a.label)); reload(); }
				catch (err) { toast(err.message, true); idle(); }
			};
			if (!a.confirm) { doIt(); return; }
			acts.replaceChildren(h("span", { class: "adv-ask" }, tr(a.confirm)),
				h("button", { class: "btn sm primary", onclick: doIt }, "Confirm"),
				h("button", { class: "btn sm ghost", onclick: idle }, "Cancel"));
		}
		idle();
		r.append(h("span", { class: "st-dot " + (it.severity === "info" ? "idle" : it.severity) }),
			h("div", { class: "adv-text" }, h("b", {}, it.agent), h("span", {}, tr(it.text).startsWith(it.agent + " ") ? tr(it.text).slice(it.agent.length + 1) : tr(it.text))), acts);
		return r;
	};
	return panel(tr(`Needs a look · ${items.length}`), null, h("div", { class: "adv-list" }, items.map(row)));
}

/**
 * The first success, for a Studio that never ran anything: pick an agent, ask it something, keep
 * that as its first Crivo case. Each step ticks itself from the real data; it can be dismissed.
 */
function onboardCard(ob, agents, reload) {
	if (!ob || !["active", "ready"].includes(ob.state)) return null;
	const save = (body) => api.put("/onboarding", body).then(reload).catch((e) => toast(e.message, true));
	if (ob.state === "ready") {
		api.put("/onboarding", { state: "done" }).catch(() => {});
		return h("section", { class: "card ob-card ob-ready" },
			h("span", { class: "ob-check" }, icon("approve")),
			h("b", {}, "Ready: an agent, an answer and its first test"),
			h("span", { class: "grow" }),
			ob.agent ? h("a", { class: "btn sm", href: `#/crivo/${encodeURIComponent(ob.agent)}` }, icon("crivo"), "Open the Crivo") : null);
	}
	const st = ob.steps || {};
	const done = ["pick", "run", "test"].filter((k) => st[k]).length;
	const agent = ob.agent || (agents.find((a) => a.name === "assistant") || agents[0])?.name;
	const names = new Set(agents.map((a) => a.name));
	const picks = ["assistant", "weatherman", "coder", "researcher"].filter((n) => names.has(n));
	const step = (n, key, title, body, ready = true) => h("div", { class: "ob-step" + (st[key] ? " done" : ready ? " now" : " later") },
		h("span", { class: "ob-num" }, st[key] ? icon("approve") : String(n)),
		h("div", { class: "ob-body" }, h("b", {}, title), body));
	const making = async (btn) => {
		btn.disabled = true;
		try { await api.post(`/crivo/${encodeURIComponent(ob.run.agent)}/cases`, { input: ob.run.input, tools: ob.run.tools || [] }); toast(tr("Case added")); reload(); }
		catch (e) { btn.disabled = false; toast(e.message, true); }
	};
	return h("section", { class: "card ob-card" },
		h("header", {},
			h("h2", {}, "First success"),
			h("span", { class: "ob-bar" }, h("i", { style: { width: `${(done / 3) * 100}%` } })),
			h("span", { class: "ob-count" }, tr(`${done}/3`)),
			h("span", { class: "grow" }),
			h("button", { class: "btn sm ghost", title: "Hide this", onclick: () => save({ state: "dismissed" }) }, icon("x"))),
		h("div", { class: "ob-steps" },
			step(1, "pick", "Pick an agent", st.pick
				? h("div", { class: "ob-do" }, h("code", {}, ob.agent), h("button", { class: "btn sm ghost", onclick: () => save({ agent: picks.find((p) => p !== ob.agent) || ob.agent }) }, "Change"))
				: h("div", { class: "ob-do" }, picks.map((p) => h("button", { class: "chip", onclick: () => save({ agent: p }) }, p)),
					h("a", { class: "small", href: "#/agent/new" }, "or a template"))),
			step(2, "run", "Ask it something", h("div", { class: "ob-do" },
				st.run ? h("span", { class: "small muted clip", title: ob.run?.input || "" }, clip(ob.run?.input, 42))
					: h("button", { class: "btn sm" + (st.pick ? " primary" : ""), onclick: go(`#/play/agent/${encodeURIComponent(agent || "")}`, SHOWCASE[agent]?.ask || "What can you do?") }, icon("play"), tr(`Ask ${agent}`))), st.pick),
			step(3, "test", "Keep it as a test", h("div", { class: "ob-do" },
				h("button", { class: "btn sm" + (st.run ? " primary" : ""), disabled: !st.run || st.test ? true : null, onclick: (e) => making(e.currentTarget) }, icon("crivo"), "Make it a test")), st.run)));
}

function panel(title, link, ...body) {
	return h("section", { class: "card dpanel" },
		h("header", {}, h("h2", {}, title), link ? h("a", { href: link[0] }, link[1], icon("arrow")) : null),
		...body);
}

export async function homeView() {
	const o = await refresh();
	const agents = o.agents || [];
	const flows = o.flows || [];
	const el = h("div", { class: "page dash" });
	const learn = h("details", { class: "dash-learn" },
		h("summary", {}, "How an agent works"),
		h("div", { class: "card concept" },
			h("div", { class: "concept-text" },
				h("div", { class: "ex-trace" },
					h("div", {}, h("span", { class: "who" }, "you"), "How much is 250 dollars in reais?"),
					h("div", { style: { "--k": "var(--c-model)" } }, h("span", { class: "who" }, "think"), "I need today's rate."),
					h("div", { style: { "--k": "var(--c-tools)" } }, h("span", { class: "who" }, "act"), h("code", {}, "convertCurrency(250, \"USD\")")),
					h("div", { style: { "--k": "var(--c-memory)" } }, h("span", { class: "who" }, "look"), h("code", {}, "{ amount: 1423.22, currency: \"BRL\" }")),
					h("div", { class: "ans" }, h("span", { class: "who" }, "answer"), "250 dollars are about R$ 1,423.22 today."))),
			loopFigure()));
	const body = h("div");
	el.append(body, learn);

	async function load() {
		const [stats, live, runs, health, triggers, confirms, reco, pub, tools, sugg, advice, ob] = await Promise.all([
			api.get("/metrics?hours=24").catch(() => []),
			api.get("/runs/live").catch(() => []),
			api.get("/runs?limit=12").catch(() => []),
			api.get("/health/agents?days=7").catch(() => ({ agents: [] })),
			api.get("/triggers").catch(() => []),
			api.get("/confirmations").catch(() => []),
			api.get("/crivo/recommendations").catch(() => ({})),
			api.get("/agents-published").catch(() => ({})),
			api.get("/tools").catch(() => []),
			api.get("/crivo-suggestions").catch(() => ({ total: 0, agents: {} })),
			api.get("/advice").catch(() => []),
			api.get("/onboarding").catch(() => null),
		]);
		const decided = await api.get("/decisions?limit=5").catch(() => []);
		const byAgent = Object.fromEntries((health.agents || []).map((a) => [a.agent, a]));
		const model = stats.filter((s) => s.model !== "flow");
		const runs24 = model.reduce((n, s) => n + s.runs, 0);
		const failed24 = model.reduce((n, s) => n + s.failed, 0);
		const spent = (health.agents || []).reduce((n, a) => n + (a.spentUsd || 0), 0);
		const hosted = (o.models || []).filter((m) => m.provider).length;
		const local = (o.models || []).length - hosted;
		const names = new Set(agents.map((a) => a.name));
		const problems = (health.agents || []).filter((a) => names.has(a.agent) && a.verdict !== "healthy" && a.verdict !== "few runs").length;

		const suggFirst = Object.keys(sugg.agents || {})[0];
		const kpi = (value, label, href, cls) => h(href ? "a" : "div", { class: "dk" + (cls ? " " + cls : ""), href }, h("b", {}, String(value)), h("span", {}, label));
		const top = h("div", { class: "dash-top" },
			h("div", { class: "dash-title" },
				h("h1", {}, "Workbench"),
				h("span", { class: "sys " + (o.ollama.reachable ? "ok" : "bad"), title: o.ollama.url }, o.ollama.reachable ? tr(`Ollama · ${local} models`) : "Ollama offline"),
				hosted ? h("span", { class: "sys ok" }, tr(`${hosted} paid`)) : null,
				h("span", { class: "grow" }),
				h("a", { need: "editor", class: "btn hot", href: "#/agent/new" }, icon("plus"), "New agent"),
				h("a", { need: "editor", class: "btn", href: "#/flow/new" }, icon("flow"), "New flow"),
				h("a", { need: "editor", class: "btn", href: "#/tool/new" }, icon("tools"), "New tool"),
				h("a", { class: "btn", href: "#/triggers" }, icon("clock"), "New trigger")),
			h("div", { class: "dash-kpis sg-kpis" },
				kpi(runs24, tr("runs in 24 h"), "#/metrics"),
				kpi(runs24 ? Math.round(100 * (runs24 - failed24) / runs24) + "%" : "–", tr("finished well"), "#/metrics", failed24 ? "warn" : ""),
				kpi(live.length, tr("running now"), "#/play", live.length ? "live" : ""),
				kpi(confirms.length, tr("waiting for you"), "#/play", confirms.length ? "wait" : ""),
				kpi(problems, tr("agents with problems"), "#/metrics", problems ? "bad" : ""),
				kpi(sugg.total || 0, tr("test suggestions"), suggFirst ? `#/crivo/${encodeURIComponent(suggFirst)}?suggest=1` : "#/crivo", sugg.total ? "warn" : ""),
				kpi("US$ " + spent.toLocaleString(document.documentElement.lang || undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 }), tr("spent this month"), "#/metrics")));

		const agentRows = [...agents].sort((a, b) => (byAgent[b.name]?.runs || 0) - (byAgent[a.name]?.runs || 0) || a.name.localeCompare(b.name));
		const agentsPanel = panel("Agents", ["#/agents", tr(`all ${agents.length}`)],
			agents.length ? h("table", { class: "tbl dtbl agents-t" },
				h("thead", {}, h("tr", {}, ["Agent", "Model", "Runs 7 d", "Failed", "p50", "Status", ""].map((c) => h("th", {}, c)))),
				h("tbody", {}, agentRows.map((a) => {
					const hl = byAgent[a.name];
					const r = reco[a.name];
					return h("tr", { class: "click", onclick: () => (location.hash = `#/agent/${encodeURIComponent(a.name)}`) },
						h("td", { title: a.description || "" }, h("b", {}, a.name),
							pub[a.name] ? h("span", { class: "badge loaded", title: "This version answers the API, the apps and the triggers" }, tr(`v${pub[a.name]} live`)) : null),
						h("td", { class: "mono small" }, a.models.chat,
							r && r.model !== a.models.chat ? h("span", { class: "badge hint", title: tr(`Smallest model that passes ${r.passRate}% of the Crivo`) }, tr(`Crivo: ${r.model}`)) : null),
						h("td", { class: "num" }, hl?.runs || 0),
						h("td", { class: "num" + (hl?.failRate > 0.2 ? " bad" : "") }, hl?.runs ? Math.round(hl.failRate * 100) + "%" : "–"),
						h("td", { class: "num" }, hl?.runs ? fmtMs(hl.p50Ms) : "–"),
						h("td", {}, status(hl)),
						h("td", { class: "act" },
							h("button", { class: "btn sm", title: "Try it", onclick: go(`#/play/agent/${encodeURIComponent(a.name)}`, SHOWCASE[a.name]?.ask) }, icon("play")),
							h("button", { class: "btn sm ghost sg-has", title: "Crivo", onclick: go(`#/crivo/${encodeURIComponent(a.name)}${sugg.agents?.[a.name] ? "?suggest=1" : ""}`) }, icon("approve"),
								sugg.agents?.[a.name] ? h("span", { class: "sg-pip", title: tr(`${sugg.agents[a.name]} test suggestions`) }, String(sugg.agents[a.name])) : null)));
				}))) : h("div", { class: "empty" }, h("a", { href: "#/agent/new" }, "Create your first agent")));

		const flowsPanel = flows.length ? panel("Flows", ["#/flows", tr(`all ${flows.length}`)],
			h("table", { class: "tbl dtbl" }, h("tbody", {}, flows.map((f) => h("tr", { class: "click", onclick: () => (location.hash = `#/flow/${encodeURIComponent(f.name)}`) },
				h("td", { title: f.description || "" }, h("b", {}, f.name)),
				h("td", { class: "small muted" }, f.steps.map((s) => s.type === "approve" ? tr("you") : s.type === "parallel" ? (s.agents || []).join(" + ") : s.agent).join(" → ")),
				h("td", { class: "act" }, h("button", { class: "btn sm", title: "Run it", onclick: go(`#/play/flow/${encodeURIComponent(f.name)}`) }, icon("play")))))))) : null;

		const runsPanel = panel("Recent runs", ["#/metrics", "Metrics"],
			runs.length ? h("table", { class: "tbl dtbl runs-t" },
				h("thead", {}, h("tr", {}, ["When", "Agent", "Asked", "From", "Took", ""].map((c) => h("th", {}, c)))),
				h("tbody", {}, runs.map((r) => h("tr", { class: "click", onclick: () => showRun(r.id) },
					h("td", { class: "small nowrap" }, rel(r.startedAt)),
					h("td", {}, h("b", {}, r.agent)),
					h("td", { class: "small clip", title: r.input || "" }, clip(r.input, 70)),
					h("td", { class: "small muted" }, liveSource(r.source)),
					h("td", { class: "num" }, fmtMs(r.durationMs)),
					h("td", {}, h("span", { class: "st-dot " + (r.status === "completed" ? "ok" : "bad"), title: r.error || "" }, r.status === "completed" ? "ok" : "failed")))))) : h("div", { class: "empty" }, h("a", { href: "#/play" }, "No runs yet: open the Playground")));

		const livePanel = panel("Running now", null,
			live.length ? h("div", { class: "dlist" }, live.map((r) =>
				h("a", { class: "live-row", href: r.source === "crivo" ? `#/crivo/${encodeURIComponent(r.target)}` : `#/play/${r.kind === "flow" ? "flow" : "agent"}/${encodeURIComponent(r.target)}`, title: r.input || "" },
					h("i"), h("b", {}, r.target), h("span", { class: "clip" }, clip(r.input, 40)), h("small", {}, liveSource(r.source)), r.startedAt ? h("small", {}, rel(r.startedAt)) : null)))
				: h("p", { class: "quiet" }, "Nothing running."));

		const confirmPanel = confirms.length ? panel("Waiting for you", null, h("div", { class: "dlist" }, confirms.map((c) => {
			const row = h("div", { class: "ask-row" },
				h("div", {}, h("b", {}, c.tool), h("small", {}, tr(`${c.agent} · ${rel(c.createdAt)}`))),
				h("code", { title: JSON.stringify(c.arguments) }, clip(JSON.stringify(c.arguments), 80)));
			const answer = async (approved) => {
				row.querySelectorAll("button").forEach((b) => (b.disabled = true));
				try { await api.post(`/confirmations/${c.id}`, { approved }); toast(approved ? tr("Approved") : tr("Declined")); load(); }
				catch (e) { toast(e.message, true); row.querySelectorAll("button").forEach((b) => (b.disabled = false)); }
			};
			row.append(h("div", { class: "row" },
				h("button", { need: "approver", class: "btn sm primary", onclick: () => answer(true) }, icon("approve"), "Approve"),
				h("button", { need: "approver", class: "btn sm", onclick: () => answer(false) }, "Decline")));
			return row;
		}))) : null;

		const decidedPanel = decided.length ? panel("Answered lately", null, h("div", { class: "dlist" }, decided.map((d) =>
			h("div", { class: "us-decrow" }, h("i", { class: d.approved ? "yes" : "no" }),
				h("div", {}, h("b", {}, d.subject || "–"), h("small", {}, decisionText(d), d.agent ? tr(` · ${d.agent}`) : ""),
					d.comment ? h("small", { class: "muted" }, d.comment) : null))))) : null;

		const next = triggers.filter((t) => t.enabled).sort((a, b) => (a.next || Infinity) - (b.next || Infinity)).slice(0, 5);
		const trigPanel = panel("Triggers", ["#/triggers", tr(`all ${triggers.length}`)],
			next.length ? h("div", { class: "dlist" }, next.map((t) => {
				const last = t.runs?.[0];
				return h("a", { class: "trig-row", href: "#/triggers" },
					h("b", {}, t.name), h("span", { class: "small muted" }, t.agent || t.flow),
					h("span", { class: "grow" }),
					last ? h("span", { class: "st-dot " + (last.status === "completed" ? "ok" : "bad"), title: tr(`last: ${rel(last.startedAt)}`) }) : null,
					h("small", {}, t.next ? rel(t.next) : "webhook"));
			})) : h("p", { class: "quiet" }, h("a", { href: "#/triggers" }, "No triggers: run an agent on a schedule or from a webhook")));

		const stockPanel = panel("Kit", null, h("div", { class: "stock" },
			h("a", { href: "#/tools" }, h("b", {}, String(tools.length)), h("span", {}, "toolsets")),
			h("a", { href: "#/models" }, h("b", {}, String(local + hosted)), h("span", {}, "models")),
			h("a", { href: "#/flows" }, h("b", {}, String(flows.length)), h("span", {}, "flows")),
			h("a", { href: "#/integrations" }, h("b", {}, "API"), h("span", {}, "connect"))));

		body.replaceChildren(top, onboardCard(ob, agents, load) || "",
			!o.ollama.reachable ? h("p", { class: "lesson" }, tr(`Ollama is not answering at ${o.ollama.url}. Start it, or set forja.ollama-url.`)) : "",
			h("div", { class: "dash-grid" },
				h("div", { class: "dash-main" }, advicePanel(advice, load) || "", agentsPanel, runsPanel, flowsPanel || ""),
				h("div", { class: "dash-side" }, confirmPanel || "", decidedPanel || "", livePanel, trigPanel, stockPanel)));
	}

	await load();
	// A panel stays current: it reads again every few seconds while it is on screen.
	const timer = setInterval(() => {
		if (!el.isConnected) { clearInterval(timer); return; }
		if (document.hidden || el.querySelector("button:disabled, .adv-ask")) return;
		load().catch(() => {});
	}, 8000);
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
			h("a", { need: "editor", class: "btn hot", href: "#/agent/new" }, icon("plus"), "New agent")),
		h("div", { class: "rack" },
			agents.map((a) => agentCard(a, { reco, pub })),
			h("a", { need: "editor", class: "card unit new", href: "#/agent/new" }, h("span", { class: "plus" }, icon("plus")), h("h3", {}, "New agent"), h("p", {}, "Start from a template, then snap on a brain, memory, tools and a team."))),
		dropBar(agents)) };
}

export async function flowsView() {
	const o = await refresh();
	const flows = o.flows || [];
	return { el: h("div", { class: "page" },
		pageHead("Flows", "Flows", "A flow lines agents up in an order you choose: one after the other, several at once, and you approving before it goes on. Use it when the process is known and has to come out the same way every time.",
			h("a", { need: "editor", class: "btn hot", href: "#/flow/new" }, icon("flow"), "New flow")),
		h("div", { class: "rack" },
			flows.map(flowCard),
			h("a", { need: "editor", class: "card unit new", href: "#/flow/new" }, h("span", { class: "plus" }, icon("flow")), h("h3", {}, "New flow"), h("p", {}, "Line agents up one after the other, side by side, with you approving in the middle.")))) };
}
