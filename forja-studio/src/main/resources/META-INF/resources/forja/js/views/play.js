// The playground: talk to an agent or run a flow, and watch the bench light up as it works.
import { t as tr } from "../i18n.js";
import { api, stream } from "../api.js";
import { h, icon, swatch, toast, fmtMs, COLORS } from "../ui.js";
import { decisionText, fillDecisions } from "./users.js";
import { createCanvas, agentLayout } from "../canvas.js";
import { store, refresh } from "../app.js";
import { agentBlocks, loopStrip } from "./agent.js";
import { createTrack } from "../track.js";
import { traceLine, metaLine, usd } from "../trace.js";
import { SHOWCASE } from "./home.js";
import { renderInto } from "../md.js";
import { createPhase, progress } from "../phase.js";
import { createCompare } from "./compare.js";

const newSession = () => "s-" + Math.random().toString(36).slice(2, 10);
const short = (v, n = 90) => { const x = String(v ?? "").replace(/\s+/g, " ").trim(); return x.length > n ? x.slice(0, n) + "…" : x; };
const blockKind = (b) => !b ? "tools" : b.startsWith("team:") ? "team" : b.startsWith("mcp:") ? "mcp" : ({ memory: "memory", knowledge: "knowledge", vision: "vision" })[b] || "tools";

export async function playView(kind, name) {
	await refresh();
	const o = store.overview;
	if (!kind || !name || (kind !== "agent" && kind !== "flow")) return picker(o, await api.get("/runs/live").catch(() => []));

	const isFlow = kind === "flow";
	let spec;
	try { spec = (await api.get(`/${isFlow ? "flows" : "agents"}/${encodeURIComponent(name)}`)).spec; }
	catch (e) { return h("div", { class: "page" }, h("div", { class: "empty" }, e.message)); }
	if (!isFlow) spec = { ...spec, memory: spec.memory || { turns: 8, longTerm: true, recall: 3 }, tools: spec.tools || [], confirm: spec.confirm || [], mcp: spec.mcp || [], knowledge: spec.knowledge || [], team: spec.team || [] };

	// an agent keeps its conversation across visits; "New conversation" starts another one
	const sessionKey = `forja.session.${spec.name}`;
	let session = isFlow ? null : localStorage.getItem(sessionKey) || newSession();
	if (!isFlow) localStorage.setItem(sessionKey, session);
	let images = [];
	let running = null; // { controller, runId }
	let pending = new Set(); // confirmations still waiting for an answer
	let gone = false; // the view was left: stop drawing
	const timers = [];

	// ---------- the bench ----------
	const canvas = isFlow ? null : createCanvas({ editable: false });
	const track = isFlow ? createTrack(spec, o.agents) : null;
	const liveEl = h("span", { class: "live" });
	const statusEl = h("span", { class: "status" }, "idle");
	const legend = h("div", { class: "stage-legend" },
		h("span", {}, h("i", { class: "hot" }), "working now"), h("span", {}, h("i", { class: "done" }), "done"),
		h("span", {}, h("i", { class: "wait" }), "waiting for you"), h("span", {}, h("i"), "not yet"));
	const enc = encodeURIComponent(spec.name);
	const ship = h("div", { class: "ship", title: "Liked it? These take it to production" },
		h("span", { class: "ship-label" }, "Take it live"),
		h("a", { class: "btn ghost sm", href: "#/integrations", title: "Call it from any app, with the OpenAI or the Anthropic API" }, icon("plug"), "API"),
		!isFlow ? h("a", { class: "btn ghost sm", href: `#/agent/${enc}?tab=export`, title: "Download it as a project with a Dockerfile" }, icon("save"), "Project") : null,
		!isFlow ? h("a", { class: "btn ghost sm", href: `#/crivo/${enc}`, title: "Check it against a set of questions before you ship" }, icon("crivo"), "Crivo") : null);
	const reelHead = h("div", { class: "reel-head" });
	const reelTrack = h("div", { class: "reel-track" });
	const reel = h("section", { class: "reel" }, reelHead, reelTrack);
	const stage = h("section", { class: "play-stage" },
		h("div", { class: "stage-bar" }, swatch(isFlow ? "flow" : "agent"), h("b", {}, spec.name), liveEl, statusEl,
			h("div", { style: { flex: 1 } }), ship,
			h("a", { class: "btn ghost sm", href: `#/${isFlow ? "flow" : "agent"}/${enc}` }, "Edit")),
		legend, isFlow ? track.el : canvas.el, reel);

	// ---------- the reel: each move of the run, the moment it happens ----------
	const cards = new Map();
	function reelReset(label) {
		cards.clear();
		reelTrack.replaceChildren(h("div", { class: "reel-empty" }, "Send a message: each move shows up here, the moment it happens."));
		reelHead.replaceChildren(h("b", {}, label), h("span", { class: "muted small" }, "each move, in order"));
	}
	function card(key, kind, title, sub, state) {
		reelTrack.querySelector(".reel-empty")?.remove();
		if (reelTrack.children.length) reelTrack.append(h("span", { class: "reel-arrow" }, icon("arrow")));
		const c = h("div", { class: "move " + state, style: { "--k": COLORS[kind] || "var(--ink)" } },
			h("div", { class: "mv-top" }, swatch(kind), h("b", {}, title), h("span", { class: "mv-t" })),
			h("small", { class: "mv-sub" }, sub || ""));
		reelTrack.append(c);
		if (key) cards.set(key, c);
		reelTrack.scrollLeft = reelTrack.scrollWidth;
		return c;
	}
	function settle(key, state, title, sub, ms) {
		const c = cards.get(key);
		if (!c) return;
		c.className = "move " + state;
		if (title) c.querySelector("b").textContent = title;
		if (sub !== undefined && sub !== null) c.querySelector(".mv-sub").textContent = sub;
		if (ms !== undefined) c.querySelector(".mv-t").textContent = fmtMs(ms);
		cards.delete(key);
	}
	/** What the run cost, counted up when it ends. */
	function score(d, live) {
		const tokens = (d.promptTokens || 0) + (d.completionTokens || 0);
		const items = [
			[d.modelCalls || 0, tr("model calls")], [d.toolCalls || 0, tr("tool calls")], [tokens, tr("tokens")],
			[fmtMs(d.durationMs || 0), tr("total")], [d.costUsd ? usd(d.costUsd) : tr("free"), d.costUsd ? tr("cost") : tr("local model")]];
		reelHead.replaceChildren(h("b", {}, live ? "Done" : "Last answer"),
			h("div", { class: "score" + (live ? " pop" : "") }, items.map(([v, l], i) => h("span", { style: { "--i": i } }, h("b", {}, String(v)), h("small", {}, l)))));
		if (live) ship.classList.add("ready");
	}
	reelReset("Live");
	let loop = null;

	function drawBench() {
		if (isFlow) { track.reset(); return; }
		const list = agentBlocks(spec, o);
		const lay = agentLayout(list, canvas.el.clientWidth || 1000, false);
		loop = loopStrip();
		canvas.setGraph({
			nodes: [{ id: "core", core: true, kind: "agent", label: "agent", title: spec.name, x: lay.core.x, y: lay.core.y, body: h("div", {}, spec.description || ""), extra: loop }, ...lay.blocks],
			zones: lay.zones,
			wires: lay.blocks.map((b) => ({ from: b.id, to: "core" })),
		});
	}

	/** Lights one move of the agent loop; the ones before it stay marked as passed. */
	function loopAt(k) {
		if (!loop) return;
		for (const span of loop.children) {
			if (span.classList.contains("on") && span.dataset.k !== k) { span.classList.remove("on"); span.classList.add("was"); }
			if (span.dataset.k === k) { span.classList.add("on"); span.classList.remove("was"); }
		}
	}
	function loopReset() { loop?.querySelectorAll("span").forEach((x) => x.classList.remove("on", "was")); }

	// ---------- the conversation ----------
	const suggestions = SHOWCASE[spec.name] ? [SHOWCASE[spec.name].ask, "What can you do?"]
		: isFlow ? ["Why do birds migrate?", "The history of the espresso machine"]
		: (spec.tools || []).includes("tasks") ? ["Add a task: renew my passport next friday", "What do I have to do?", "Remember that I prefer short answers"]
			: ["What can you do?", "Explain in two lines what you are for"];
	const welcome = () => h("div", { class: "welcome" },
		h("h3", {}, isFlow ? tr(`${spec.steps.length} steps, in order`) : tr(`Talk to ${spec.name}`)),
		h("div", {}, isFlow ? "Send a topic. Each step lights up on the right as it works, with its time and what it hands on." : "Every move it makes lights up on the right: what it recalls, which model thinks, which tool it uses."),
		h("div", { class: "chips" }, suggestions.map((t) => h("button", { class: "chip", onclick: () => { input.value = tr(t); send(); } }, t))));
	const msgs = h("div", { class: "msgs" }, h("div", { class: "empty small" }, "Loading the history…"));
	const input = h("textarea", { class: "input", rows: 1, placeholder: isFlow ? "What should the flow work on?" : tr(`Message ${spec.name}…`) });
	const preset = sessionStorage.getItem("forja.ask");
	if (preset) { input.value = preset; sessionStorage.removeItem("forja.ask"); }
	const thumbs = h("div", { class: "thumbs" });
	const sendBtn = h("button", { need: "editor", class: "btn primary", title: "Send (Enter)" }, icon("send"));
	const file = h("input", { type: "file", accept: "image/*", multiple: true });
	const attach = !isFlow ? h("label", { class: "btn attach", title: spec.models.vision ? tr(`Attach an image (${spec.models.vision} looks at it)`) : "Attach an image (add a vision model to the agent to use it)" }, icon("clip"), file) : null;

	const header = h("header", {},
		h("a", { class: "btn ghost", href: "#/play" }, "←"),
		h("div", { style: { minWidth: 0, flex: 1 } }, h("div", { class: "eyebrow" }, isFlow ? "flow" : "agent"), h("b", {}, spec.name)),
		!isFlow ? h("button", { class: "btn", title: "Start over: the agent forgets this conversation (long-term memories stay)", onclick: async () => {
			if (running) return;
			await api.del(`/agents/${encodeURIComponent(spec.name)}/sessions/${session}`).catch(() => null);
			session = newSession();
			localStorage.setItem(sessionKey, session);
			msgs.replaceChildren(welcome());
			canvas.clearHeat();
			loopReset();
			toast("New conversation");
		} }, icon("plus"), "New conversation") : null);

	// ---------- the lab: try another model without touching the agent ----------
	let labModel = "";
	const others = (o.models || []).filter((m) => !m.name.includes("embed") && (m.capabilities || []).includes("completion") && m.name !== spec.models?.chat);
	const lab = !isFlow && others.length ? h("div", { class: "lab" }, icon("spark"), h("span", {}, "Try it with"),
		h("select", { class: "input", onchange: (e) => { labModel = e.target.value; lab.classList.toggle("on", !!labModel); } },
			h("option", { value: "" }, tr(`its own model · ${spec.models.chat}`)),
			others.map((m) => h("option", { value: m.name }, m.name + (m.provider ? tr(" · paid") : "")))),
		h("small", {}, "only for this test: the agent stays as it is")) : null;

	// ---------- compare: the same question to 2 or 3 models, side by side ----------
	const compare = lab ? createCompare(spec, [{ name: spec.models.chat, own: true }, ...others], makeTest) : null;
	const modeKey = `forja.comparing.${spec.name}`;
	let comparing = false;
	const compareBtn = compare ? h("button", { class: "btn pgx-toggle", title: "Send the same question to 2 or 3 models, side by side", onclick: () => setComparing(!comparing) }, icon("metrics"), h("span", {}, "Compare")) : null;
	if (compareBtn) header.insertBefore(compareBtn, header.lastChild);
	function setComparing(on) {
		if (running || !compare) return;
		comparing = on;
		compareBtn.classList.toggle("on", on);
		el.classList.toggle("pgx-comparing", on);
		input.placeholder = on ? tr("One question for every model…") : tr(`Message ${spec.name}…`);
		if (on) localStorage.setItem(modeKey, "1"); else localStorage.removeItem(modeKey);
		input.focus();
	}

	const chat = h("section", { class: "play-chat" }, header, lab, compare?.pick, msgs, compare?.board, thumbs,
		h("div", { class: "composer" }, attach, input, sendBtn));

	file?.addEventListener("change", async () => {
		for (const f of file.files) {
			const url = await new Promise((res) => { const r = new FileReader(); r.onload = () => res(r.result); r.readAsDataURL(f); });
			images.push(url);
		}
		file.value = "";
		renderThumbs();
	});
	function renderThumbs() {
		thumbs.innerHTML = "";
		images.forEach((src, i) => thumbs.append(h("img", { src, title: "Remove", onclick: () => { images.splice(i, 1); renderThumbs(); } })));
	}
	input.addEventListener("input", () => { input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 160) + "px"; });
	input.addEventListener("keydown", (e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); } });
	sendBtn.addEventListener("click", () => (running ? cancel() : send()));

	function scroll() { msgs.scrollTop = msgs.scrollHeight; }

	async function cancel() {
		if (!running) return;
		if (running.compare) { await compare.cancel(); return; }
		if (running.runId) await api.post(`/runs/${running.runId}/cancel`).catch(() => null);
		running.controller.abort();
	}

	/** Turns a question and the tools its answer used into a Crivo case, then offers to open it. */
	async function makeTest(btn, question, tools) {
		btn.disabled = true;
		try {
			const r = await api.post(`/crivo/${encodeURIComponent(name)}/cases`, { input: question, tools });
			btn.replaceChildren(icon("crivo"), tr(`In the Crivo: ${r.id}`));
			btn.onclick = () => { location.hash = `#/crivo/${encodeURIComponent(name)}`; };
			btn.title = tr("Open the Crivo to add what a good answer must have (answer, judge)");
			btn.disabled = false;
		}
		catch (e) { btn.disabled = false; toast(e.message, true); }
	}

	// ---------- one run, live or read back ----------

	/**
	 * Draws one run in the chat and on the bench. The same events drive it whether they arrive
	 * live, are replayed when coming back to a run still going, or are read from the history.
	 */
	function present(text, sentImages, live, tag) {
		msgs.querySelector(".welcome")?.remove();
		msgs.append(h("div", { class: "msg you" }, tag ? h("span", { class: "lab-tag" }, tr(`lab · ${tag}`)) : null, text, (sentImages || []).map((src) => h("img", { src }))));
		reelReset(live ? "Live" : "Last answer");
		const answer = h("div", { class: "answer thinking" }, "thinking…");
		const traceBox = h("div", { class: "trace" });
		const summary = h("summary", {}, live ? h("span", { class: "live" }) : null, h("span", {}, "x-ray of this answer"));
		const details = h("details", { class: "xray" }, summary, traceBox);
		const asks = h("div");
		const wait = live ? waitPanel(tag || (isFlow ? "flow" : spec.models?.chat)) : null;
		const bot = h("div", { class: "msg bot" + (live ? "" : " past") }, details, asks, wait?.el, answer);
		msgs.append(bot);
		scroll();

		canvas?.clearHeat();
		track?.reset();
		loopReset();

		let draft = "";
		const usedTools = new Set(); // tools the agent itself called: what a test of this answer expects
		let modelBlock = "model:chat";
		const toolBlock = new Map();
		let lastStep = null;
		let finished = false;
		let base = Infinity; // when the run started, on this machine's clock
		const status = (s) => { if (live) statusEl.textContent = s; };

		const heatBlock = (block, state) => {
			if (!block || !canvas) return;
			const id = { memory: "memory:long", vision: "model:vision" }[block]
				|| (block === "knowledge" ? "knowledge:" + (spec.knowledge?.[0] || "") : block);
			canvas.heat(id, state);
			canvas.wireHeat(id, "core", state === "hot" ? "hot" : state === "done" ? "done" : null);
		};

		const on = (e) => {
			if (gone) return;
			const d = e.data || {};
			const t = e.t || 0;
			if (live) base = Math.min(base, Date.now() - t);
			wait?.on(e);
			const line = traceLine(e, spec.name);
			if (line) { traceBox.append(line); if (live) scroll(); }
			const sub = !isFlow && d.agent && d.agent !== spec.name; // a teammate is working
		const who = d.agent || spec.name;
		switch (e.type) {
			case "route": card(null, "model", tr(`Routed: ${d.decision}`), d.model, "done"); break;
			case "memory.recalled": card(null, "memory", tr(`Recalled ${d.items?.length || 0}`), short((d.items || []).join(" · ")), "done"); break;
			case "model.started": card("m:" + who, sub ? "team" : "model", sub ? tr(`${d.agent} is thinking`) : tr("Thinking"), d.model, "hot"); break;
			case "model.completed": settle("m:" + who, "done", sub ? tr(`${d.agent} thought`) : tr("Thought"), d.toolCalls?.length ? "→ " + d.toolCalls.join(", ") : tr("wrote the answer"), d.ms); break;
			case "model.failed": settle("m:" + who, "failed", tr("Model failed"), d.error); break;
			case "tool.started": card("t:" + d.name, blockKind(d.block), d.block?.startsWith("team:") ? tr(`Asked ${d.block.slice(5)}`) : tr(`Used ${d.name}`), short(d.arguments), "hot"); break;
			case "tool.completed": settle("t:" + d.name, "done", null, short(d.result), d.ms); break;
			case "tool.failed": settle("t:" + d.name, "failed", null, d.error); break;
			case "repair": card(null, "approve", tr("Repaired"), tr(d.detail || ""), "warn"); break;
			case "model.escalated": card(null, "model", tr("Next model"), tr(`${d.from} → ${d.to}`), "warn"); break;
			case "confirm.required": card(null, "approve", tr("Waiting for you"), d.tool, "warn"); break;
			case "approve.required": card(null, "approve", tr("Waiting for you"), d.step, "warn"); break;
			case "step.started": card("s:" + d.step, "agent", tr(`Step ${d.step}`), d.agent, "hot"); break;
			case "step.completed": settle("s:" + d.step, "done", null, short(d.output)); break;
			case "run.completed": card(null, "spark", tr("Answered"), short(d.output), "done answer"); score(d, live); break;
			case "run.failed": card(null, "x", tr("Failed"), short(d.error), "failed"); break;
		}
		switch (e.type) {
				case "run.started": if (live && running) running.runId = d.runId; status(tr("running")); break;
				case "route": {
					const role = Object.entries(spec.models || {}).find(([, m]) => m === d.model)?.[0];
					if (role) modelBlock = "model:" + role;
					heatBlock("model:router", "done");
					loopAt("route");
					break;
				}
				case "memory.recalled": heatBlock("memory", "done"); loopAt("recall"); break;
				case "model.started":
					draft = "";
					status(d.warm === false ? tr(`loading ${d.model} into memory…`) : tr(`${d.model || "model"} thinking`));
					if (isFlow) { if (lastStep) track.model(lastStep, d.model, d.warm !== false); break; }
					if (sub) { heatBlock("team:" + d.agent, "hot"); break; }
					canvas.heat("core", "hot");
					heatBlock(modelBlock, "hot");
					loopAt("think");
					if (d.warm === false && answer.classList.contains("thinking")) answer.textContent = tr(`${d.model} is not in memory yet: Ollama is loading it. With no GPU this takes a minute or two, then it stays warm.`);
					break;
				case "model.completed":
					if (!isFlow && !sub) heatBlock(modelBlock, "done");
					break;
				case "text":
					draft += d.delta || "";
					if (isFlow) { if (lastStep) track.text(lastStep, d.delta || ""); break; }
					if (!sub) { renderInto(answer, draft); answer.classList.remove("thinking"); loopAt("answer"); if (live) scroll(); }
					break;
				case "tool.started":
					if (!sub && !isFlow) usedTools.add(d.name);
					status(tr(`using ${d.name}`));
					toolBlock.set(d.name, d.block);
					if (isFlow) { if (lastStep) track.tool(lastStep, d.name); }
					else { heatBlock(d.block, "hot"); loopAt("act"); }
					break;
				case "tool.completed": if (!isFlow) heatBlock(d.block, "done"); break;
				case "tool.failed": if (!isFlow) heatBlock(toolBlock.get(d.name), "failed"); break;
				case "step.started": {
					track.start(d.step, d.model, t);
					lastStep = d.step;
					status(tr(`step ${d.step}`));
					answer.textContent = tr(`${d.agent} is working on ${d.step}…`);
					answer.classList.add("thinking");
					break;
				}
				case "step.completed": track.done(d.step, d.output, t); break;
				case "confirm.required": asks.append(confirmCard(d, live || pending.has(d.id))); if (live) scroll(); break;
				case "approve.required": lastStep = d.step; track.wait(d.step, t); answer.textContent = tr("Waiting for your approval…"); asks.append(approveCard(d)); if (live) scroll(); break;
				case "approve.answered":
					track.answered(lastStep, d.approved, t);
					asks.querySelectorAll(".ask.approve").forEach((c) => closeCard(c, d.approved ? "Approved." : "Stopped here."));
					break;
				case "run.completed":
				case "run.failed":
					finished = true;
					if (!isFlow) { canvas.heat("core", e.type === "run.completed" ? "done" : "failed"); loopAt(null); }
					if (isFlow && lastStep && e.type === "run.failed") track.fail(lastStep, d.error);
					answer.classList.remove("thinking");
					if (e.type === "run.failed") { answer.classList.add("failed"); answer.textContent = d.error ? tr(d.error) : tr("The run failed."); }
						else if (d.output || draft) renderInto(answer, d.output || draft); else answer.textContent = tr("(no answer)");
						bot.append(metaLine(d));
						bot.append(h("div", { class: "after-row" },
							h("button", { class: "btn ghost sm again", title: "Send the same message again, with the model picked in the lab", onclick: () => { if (running) return; input.value = text; send(); } }, icon("route"), "Ask again"),
							!isFlow && e.type === "run.completed" ? h("button", { class: "btn ghost sm again", title: "Save this question as a Crivo case: it checks the same tools are used, in the same language, every time", onclick: (ev) => makeTest(ev.currentTarget, text, [...usedTools]) }, icon("crivo"), "Make it a test") : null));
					summary.replaceChildren(h("span", {}, tr(`x-ray · ${traceBox.children.length} events · ${fmtMs(d.durationMs)}`)));
					break;
			}
			if (wait && !finished && wait.text) status(tr(wait.text));
		};

		/**
		 * The waiting panel: what the run is doing now, in a few words, and how long it has
		 * been against how long this agent usually takes on this model.
		 */
		function waitPanel(model) {
			const phase = createPhase(isFlow ? null : spec.name);
			const text = h("b", { class: "pgx-ph-text" }, "getting ready");
			const clock = h("span", { class: "pgx-ph-clock" });
			const fill = h("i");
			const bar = h("div", { class: "pgx-bar" }, fill);
			const note = h("small", { class: "pgx-ph-note" });
			const el = h("div", { class: "pgx-phase", "data-k": "start" }, h("div", { class: "pgx-ph-top" }, h("span", { class: "pgx-dot" }), text, clock), bar, note);
			let eta = null; // { p50Ms, p90Ms, runs, loaded, model }
			let etaModel = null;
			const loadEta = (m) => {
				if (!m || m === etaModel) return;
				etaModel = m;
				api.get(`/agents/${encodeURIComponent(spec.name)}/eta?model=${encodeURIComponent(m)}`)
					.then((r) => { if (etaModel === m) { eta = r; panel.tick(); } }).catch(() => null);
			};
			const panel = {
				el,
				get text() { return phase.text; },
				on(e) {
					const p = phase.on(e);
					if (e.type === "route" && e.data?.model) loadEta(e.data.model);
					if (e.type === "model.escalated" && e.data?.to) loadEta(e.data.to);
					if (e.type === "run.completed" || e.type === "run.failed") { el.remove(); return; }
					if (!p.text) return;
					text.textContent = tr(p.text);
					el.dataset.k = p.key;
					panel.tick();
				},
				tick() {
					if (!el.isConnected) return;
					const ms = base === Infinity ? 0 : Date.now() - base;
					const typical = eta?.runs ? eta.p50Ms : 0;
					clock.textContent = typical ? tr(`${fmtMs(ms)} of ~${fmtMs(typical)}`) : fmtMs(ms);
					fill.style.width = (progress(ms, typical) * 100).toFixed(1) + "%";
					bar.hidden = !typical;
					const late = typical && ms > Math.max(eta.p90Ms || 0, typical * 1.5);
					el.classList.toggle("pgx-late", !!late);
					note.textContent = phase.key === "load" || (eta?.loaded === false && phase.key === "start")
						? tr("the first call loads the model: it takes longer")
						: late ? tr("taking longer than usual")
						: typical ? tr(`usually takes ~${fmtMs(typical)}`) : "";
					note.title = eta?.runs ? tr(`based on the last ${eta.runs} runs on ${eta.model}`) : "";
				},
			};
			loadEta(model);
			return panel;
		}

		return {
			on,
			finished: () => finished,
			now: () => (base === Infinity ? 0 : Date.now() - base),
			/** A run followed again: its clock counts from when it really started, not from now. */
			since(startedAt) { if (startedAt) base = Math.min(base, startedAt); },
			/** The run ended without its last event (stopped, or the stream broke). */
			tick() { wait?.tick(); },
			fail(message) {
				wait?.el.remove();
				if (finished) return;
				answer.classList.remove("thinking");
				answer.classList.add("failed");
				answer.textContent = message;
				track?.settle();
			},
			close() {
				summary.querySelector(".live")?.remove();
				if (!live) asks.querySelectorAll(".ask.approve").forEach((c) => closeCard(c));
			},
			remove() { bot.previousElementSibling?.remove(); bot.remove(); },
		};
	}

	/** Shows a run as it happens, until it ends or the view is left (the run goes on). */
	async function watch(view, path, body) {
		const controller = new AbortController();
		running = { controller, runId: null };
		sendBtn.replaceChildren(icon("stop"));
		sendBtn.classList.add("hot");
		const tick = setInterval(() => { liveEl.textContent = tr("● ") + fmtMs(view.now()); view.tick(); }, 200);
		timers.push(tick);
		track?.clock(view.now);
		let ended = false; // the run was already over when we asked to follow it
		const on = (e) => { if (e.type === "run.gone") ended = true; else view.on(e); };
		try {
			await stream(path, body, on, controller.signal);
			if (!view.finished() && !ended) throw new Error(tr("The stream ended before the run finished."));
		}
		catch (err) {
			if (!gone) view.fail(err.name === "AbortError" ? tr("Stopped.") : err.message);
		}
		finally {
			clearInterval(tick);
			view.close();
			track?.stop();
			if (!gone) {
				liveEl.textContent = tr("");
				statusEl.textContent = tr("idle");
				running = null;
				sendBtn.replaceChildren(icon("send"));
				sendBtn.classList.remove("hot");
				input.focus();
			}
		}
		return ended;
	}

	async function send() {
		const text = input.value.trim();
		if (!text || running) return;
		if (comparing) {
			input.value = "";
			input.style.height = "auto";
			running = { compare: true };
			sendBtn.replaceChildren(icon("stop"));
			sendBtn.classList.add("hot");
			try { await compare.ask(text); }
			finally {
				if (!gone) {
					running = null;
					sendBtn.replaceChildren(icon("send"));
					sendBtn.classList.remove("hot");
					input.focus();
				}
			}
			return;
		}
		const sentImages = images;
		images = [];
		renderThumbs();
		input.value = "";
		input.style.height = "auto";
		const view = present(text, sentImages, true, labModel);
		await watch(view, "/run", isFlow ? { flow: spec.name, text } : { agent: spec.name, session, text, images: sentImages, model: labModel || undefined });
	}

	/** Draws a finished run from the history, with its x-ray. */
	function replay(record, trace) {
		const view = present(record.input, [], false);
		trace.forEach(view.on);
		if (!view.finished()) view.fail(record.error ? tr(record.error) : tr("The run did not finish."));
		track?.settle();
		view.close();
	}

	/** Coming back: the earlier runs of this agent or flow, then the one still going, if any. */
	async function restore() {
		const q = new URLSearchParams({ agent: spec.name, source: "studio", limit: isFlow ? "6" : "30" });
		if (session) q.set("session", session);
		const [live, past, waiting] = await Promise.all([
			api.get("/runs/live").catch(() => []),
			api.get(`/runs?${q}`).catch(() => []),
			api.get("/confirmations").catch(() => []),
		]);
		if (gone) return;
		pending = new Set(waiting.map((p) => p.id));
		const going = live.find((r) => r.kind === kind && r.target === spec.name && r.source === "studio" && (isFlow || r.session === session));
		const done = past.filter((r) => !going || r.id !== going.runId).reverse();
		const traces = await Promise.all(done.map((r) => api.get(`/runs/${r.id}`).catch(() => null)));
		if (gone) return;
		msgs.replaceChildren();
		if (done.length) msgs.append(h("div", { class: "history-mark" }, tr(isFlow ? `The last ${done.length} runs` : `This conversation · ${done.length} earlier messages`)));
		done.forEach((r, i) => replay(r, traces[i]?.trace || []));
		if (!done.length && !going) msgs.append(welcome());
		scroll();
		if (going) {
			toast(tr("This run is still going: following it"));
			const view = present(going.input, [], true);
			view.since(going.startedAt);
			const over = await watch(view, `/runs/${going.runId}/follow`, null);
			if (over && !gone) { // it ended between the two calls: read it back instead
				view.remove();
				const r = await api.get(`/runs/${going.runId}`).catch(() => null);
				if (r && !gone) replay(r.run, r.trace);
			}
		}
	}

	function closeCard(card, note) {
		if (card.classList.contains("closed")) return;
		card.classList.add("closed");
		card.querySelectorAll("button, input").forEach((b) => (b.disabled = true));
		if (note) card.append(h("div", { class: "small muted" }, note));
	}

	function confirmCard(d, open) {
		const card = h("div", { class: "ask" },
			h("div", { class: "q" }, tr(`${d.agent || spec.name} wants to run ${d.tool}`)),
			h("pre", {}, pretty(d.arguments)));
		const answer = async (approved) => {
			card.querySelectorAll("button").forEach((b) => (b.disabled = true));
			try {
				const r = await api.post(`/confirmations/${d.id}`, { approved });
				card.append(h("div", { class: "small" }, approved ? "Done: " : "Declined. ", h("span", { class: "mono" }, String(r.result ?? ""))),
					r.by ? h("div", { class: "small us-dec " + (approved ? "yes" : "no") }, decisionText({ by: r.by, at: r.at, approved })) : null);
			}
			catch (e) { toast(e.message, true); }
		};
		card.append(h("div", { class: "row" },
			h("button", { need: "approver", class: "btn primary", onclick: () => answer(true) }, icon("approve"), "Approve"),
			h("button", { need: "approver", class: "btn", onclick: () => answer(false) }, "Decline")));
		if (!open) { closeCard(card, "Answered."); card.append(h("div", { class: "small us-dec", "data-decision": d.id })); fillDecisions(); }
		return card;
	}

	function approveCard(d) {
		const comment = h("input", { class: "input", placeholder: "A note for the next step (optional)" });
		const card = h("div", { class: "ask approve" },
			h("div", { class: "q" }, d.question || "Continue?"),
			d.content ? h("pre", {}, d.content) : null,
			comment);
		const answer = async (approved) => {
			card.querySelectorAll("button, input").forEach((b) => (b.disabled = true));
			try {
				const r = await api.post(`/approvals/${d.id}`, { approved, comment: comment.value });
				if (r.by) card.append(h("div", { class: "small us-dec " + (approved ? "yes" : "no") }, decisionText({ by: r.by, at: r.at, approved })));
			}
			catch (e) { toast(e.message, true); }
		};
		card.append(h("div", { class: "row" },
			h("button", { need: "approver", class: "btn primary", onclick: () => answer(true) }, icon("approve"), "Approve"),
			h("button", { need: "approver", class: "btn danger", onclick: () => answer(false) }, "Stop here")));
		return card;
	}

	const el = h("div", { class: "play" }, chat, stage);
	setTimeout(() => { drawBench(); input.focus(); restore(); if (localStorage.getItem(modeKey)) setComparing(true); }, 0);
	// leaving only stops watching: the run goes on in the server, and coming back follows it again
	return { el, cleanup: () => { gone = true; compare?.leave(); timers.forEach(clearInterval); track?.stop(); running?.controller.abort(); } };
}

function pretty(args) {
	try { return JSON.stringify(JSON.parse(args), null, 2); } catch { return String(args ?? ""); }
}

function picker(o, live) {
	const chip = (text, color) => h("span", { class: "chip", style: { color } }, h("i"), text);
	const going = (kind, name) => live.filter((r) => r.kind === kind && r.target === name && r.source === "studio").length;
	const tile = (kind, name, sub, chips, go) => h("a", { class: "card tile", href: `#/play/${kind}/${encodeURIComponent(name)}` },
		h("div", { class: "row" }, swatch(kind === "flow" ? "flow" : "agent"), h("h3", {}, name),
			going(kind, name) ? h("span", { class: "running-now" }, h("i"), "running now") : null),
		h("p", {}, sub || ""), h("div", { class: "chips" }, chips),
		h("div", { class: "go" }, h("span", {}, go), icon("play")));
	return h("div", { class: "page" },
		h("div", { class: "page-head" }, h("div", { class: "grow" },
			h("div", { class: "eyebrow" }, "Playground"),
			h("h1", {}, "Talk to an agent, watch it work"),
			h("p", { class: "muted", style: { margin: "6px 0 0", maxWidth: "640px" } }, "Every model call, tool and hand-off lights up on the bench as it happens, with the time and tokens it cost."))),
		h("h4", { class: "eyebrow", style: { margin: "8px 0 10px" } }, tr(`Agents · ${o.agents.length}`)),
		h("div", { class: "grid-cards" }, o.agents.map((a) => tile("agent", a.name, a.description, [
			chip(a.models.chat, "var(--c-model)"),
			...(a.tools || []).map((t) => chip(t, "var(--c-tools)")),
			...(a.team || []).map((t) => chip(t, "var(--c-team)"))], "Talk to it"))),
		h("h4", { class: "eyebrow", style: { margin: "26px 0 10px" } }, tr(`Flows · ${o.flows.length}`)),
		o.flows.length ? h("div", { class: "grid-cards" }, o.flows.map((f) => tile("flow", f.name, f.description,
			f.steps.map((s) => chip(s.type === "approve" ? "you approve" : s.type === "parallel" ? (s.agents || []).join(" + ") : s.agent, s.type === "approve" ? "var(--muted)" : "var(--ink)")), "Run it")))
			: h("div", { class: "empty" }, "No flows yet. ", h("a", { href: "#/flow/new" }, "Build one")));
}
