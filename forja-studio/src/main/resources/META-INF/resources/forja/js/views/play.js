// The playground: talk to an agent or run a flow, and watch the bench light up as it works.
import { api, stream } from "../api.js";
import { h, icon, swatch, toast, fmtMs } from "../ui.js";
import { createCanvas, agentLayout } from "../canvas.js";
import { store, refresh } from "../app.js";
import { agentBlocks } from "./agent.js";
import { flowNodes } from "./flow.js";
import { traceLine, metaLine } from "../trace.js";

const newSession = () => "s-" + Math.random().toString(36).slice(2, 10);

export async function playView(kind, name) {
	await refresh();
	const o = store.overview;
	if (!kind || !name || (kind !== "agent" && kind !== "flow")) return picker(o);

	const isFlow = kind === "flow";
	let spec;
	try { spec = (await api.get(`/${isFlow ? "flows" : "agents"}/${encodeURIComponent(name)}`)).spec; }
	catch (e) { return h("div", { class: "page" }, h("div", { class: "empty" }, e.message)); }
	if (!isFlow) spec = { ...spec, memory: spec.memory || { turns: 8, longTerm: true, recall: 3 }, tools: spec.tools || [], confirm: spec.confirm || [], mcp: spec.mcp || [], knowledge: spec.knowledge || [], team: spec.team || [] };

	let session = newSession();
	let images = [];
	let running = null; // { controller, runId }
	const timers = [];

	// ---------- the bench ----------
	const canvas = createCanvas({ editable: false });
	const liveEl = h("span", { class: "live" });
	const statusEl = h("span", { class: "muted" }, "idle");
	const stage = h("section", { class: "play-stage" },
		h("div", { class: "stage-bar" }, swatch(isFlow ? "flow" : "agent"), h("b", {}, spec.name), liveEl, statusEl,
			h("div", { style: { flex: 1 } }),
			h("a", { class: "btn ghost", href: `#/${isFlow ? "flow" : "agent"}/${encodeURIComponent(spec.name)}` }, "Edit")),
		canvas.el);

	function drawBench() {
		if (isFlow) {
			// steps wrap into rows that fit the stage, read left to right, top to bottom
			const g = flowNodes(spec, o.agents);
			const cols = Math.max(1, Math.floor(((canvas.el.clientWidth || 600) - 40) / 240));
			g.nodes.forEach((n, i) => { n.x = 30 + (i % cols) * 240; n.y = 40 + Math.floor(i / cols) * 170; });
			g.wires.forEach((w) => { w.flow = cols > 1 && g.nodes.findIndex((n) => n.id === w.to) % cols !== 0; });
			canvas.setGraph(g);
			return;
		}
		const list = agentBlocks(spec, o);
		const lay = agentLayout(list, canvas.el.clientWidth || 900);
		canvas.setGraph({
			nodes: [{ id: "core", core: true, kind: "agent", label: "agent", title: spec.name, x: lay.core.x, y: lay.core.y, body: h("div", {}, spec.description || "") }, ...lay.blocks],
			wires: lay.blocks.map((b) => ({ from: b.id, to: "core" })),
		});
	}

	// ---------- the conversation ----------
	const msgs = h("div", { class: "msgs" },
		h("div", { class: "muted small", style: { textAlign: "center", margin: "auto 0" } },
			isFlow ? `Send a topic: it goes through ${spec.steps.length} steps.` : "Say something. Every step it takes shows up here and lights up on the bench."));
	const input = h("textarea", { class: "input", rows: 1, placeholder: isFlow ? "What should the flow work on?" : `Message ${spec.name}…` });
	const thumbs = h("div", { class: "thumbs" });
	const sendBtn = h("button", { class: "btn primary", title: "Send (Enter)" }, icon("send"));
	const file = h("input", { type: "file", accept: "image/*", multiple: true });
	const attach = !isFlow ? h("label", { class: "btn attach", title: spec.models.vision ? `Attach an image (${spec.models.vision} looks at it)` : "Attach an image (add a vision model to the agent to use it)" }, icon("clip"), file) : null;

	const header = h("header", {},
		h("a", { class: "btn ghost", href: "#/play" }, "←"),
		h("div", { style: { minWidth: 0, flex: 1 } }, h("div", { class: "eyebrow" }, isFlow ? "flow" : "agent"), h("b", {}, spec.name)),
		!isFlow ? h("button", { class: "btn", title: "Start over: the agent forgets this conversation (long-term memories stay)", onclick: async () => {
			if (running) return;
			await api.del(`/agents/${encodeURIComponent(spec.name)}/sessions/${session}`).catch(() => null);
			session = newSession();
			msgs.innerHTML = "";
			canvas.clearHeat();
			toast("New conversation");
		} }, icon("plus"), "New conversation") : null);

	const chat = h("section", { class: "play-chat" }, header, msgs, thumbs,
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
		if (running.runId) await api.post(`/runs/${running.runId}/cancel`).catch(() => null);
		running.controller.abort();
	}

	// ---------- one run ----------
	async function send() {
		const text = input.value.trim();
		if (!text || running) return;
		if (msgs.querySelector(".muted.small")) msgs.innerHTML = "";
		msgs.append(h("div", { class: "msg you" }, text, images.map((src) => h("img", { src }))));
		const sentImages = images;
		images = [];
		renderThumbs();
		input.value = "";
		input.style.height = "auto";

		const answer = h("div", { class: "answer thinking" }, "thinking…");
		const traceBox = h("div", { class: "trace" });
		const details = h("details", { open: true }, h("summary", {}, "steps"), traceBox);
		const asks = h("div");
		const bot = h("div", { class: "msg bot" }, details, asks, answer);
		msgs.append(bot);
		scroll();

		canvas.clearHeat();
		const controller = new AbortController();
		running = { controller, runId: null };
		sendBtn.replaceChildren(icon("stop"));
		sendBtn.classList.add("hot");
		const t0 = performance.now();
		const tick = setInterval(() => { liveEl.textContent = "● " + fmtMs(performance.now() - t0); }, 200);
		timers.push(tick);

		let draft = "";
		let modelBlock = "model:chat";
		const toolBlock = new Map();
		let lastStep = null;
		let finished = false;

		const heatBlock = (block, state) => {
			if (!block) return;
			const id = { memory: "memory:long", vision: "model:vision" }[block]
				|| (block === "knowledge" ? "knowledge:" + (spec.knowledge?.[0] || "") : block);
			canvas.heat(id, state);
			canvas.wireHeat(id, "core", state === "hot" ? "hot" : state === "done" ? "done" : null);
		};

		const on = (e) => {
			const d = e.data || {};
			const line = traceLine(e, spec.name);
			if (line) { traceBox.append(line); scroll(); }
			const sub = !isFlow && d.agent && d.agent !== spec.name; // a teammate is working
			switch (e.type) {
				case "run.started": running.runId = d.runId; statusEl.textContent = "running"; break;
				case "route": {
					const role = Object.entries(spec.models || {}).find(([, m]) => m === d.model)?.[0];
					if (role) modelBlock = "model:" + role;
					canvas.heat("model:router", "done");
					canvas.wireHeat("model:router", "core", "done");
					break;
				}
				case "memory.recalled": heatBlock("memory", "done"); break;
				case "model.started":
					draft = "";
					statusEl.textContent = `${d.model || "model"} thinking`;
					if (isFlow) break;
					if (sub) { heatBlock("team:" + d.agent, "hot"); break; }
					canvas.heat("core", "hot");
					heatBlock(modelBlock, "hot");
					break;
				case "model.completed":
					if (!isFlow && !sub) heatBlock(modelBlock, "done");
					break;
				case "text":
					draft += d.delta || "";
					if (!sub) { answer.textContent = draft; answer.classList.remove("thinking"); scroll(); }
					break;
				case "tool.started":
					statusEl.textContent = `using ${d.name}`;
					toolBlock.set(d.name, d.block);
					if (!isFlow) heatBlock(d.block, "hot");
					break;
				case "tool.completed": if (!isFlow) heatBlock(d.block, "done"); break;
				case "tool.failed": if (!isFlow) heatBlock(toolBlock.get(d.name), "failed"); break;
				case "step.started": {
					const ids = spec.steps.map((s) => s.id);
					const i = ids.indexOf(d.step);
					if (i > 0) canvas.wireHeat(ids[i - 1], d.step, "hot");
					canvas.heat(d.step, "hot");
					canvas.center(d.step);
					lastStep = d.step;
					statusEl.textContent = `step ${d.step}`;
					answer.textContent = `${d.agent} is working on ${d.step}…`;
					answer.classList.add("thinking");
					break;
				}
				case "step.completed": {
					const ids = spec.steps.map((s) => s.id);
					const i = ids.indexOf(d.step);
					if (i > 0) canvas.wireHeat(ids[i - 1], d.step, "done");
					canvas.heat(d.step, "done");
					break;
				}
				case "confirm.required": asks.append(confirmCard(d)); scroll(); break;
				case "approve.required": canvas.heat(d.step, "hot"); asks.append(approveCard(d)); scroll(); break;
				case "run.completed":
				case "run.failed":
					finished = true;
					if (!isFlow) canvas.heat("core", e.type === "run.completed" ? "done" : "failed");
					if (lastStep && e.type === "run.failed") canvas.heat(lastStep, "failed");
					answer.classList.remove("thinking");
					if (e.type === "run.failed") { answer.classList.add("failed"); answer.textContent = d.error || "The run failed."; }
					else answer.textContent = d.output || draft || "(no answer)";
					bot.append(metaLine(d));
					details.open = false;
					details.querySelector("summary").textContent = `${traceBox.children.length} steps · ${fmtMs(d.durationMs)}`;
					break;
			}
		};

		try {
			await stream("/run", isFlow ? { flow: spec.name, text } : { agent: spec.name, session, text, images: sentImages }, on, controller.signal);
			if (!finished) throw new Error("The stream ended before the run finished.");
		}
		catch (err) {
			if (!finished) {
				answer.classList.remove("thinking");
				answer.classList.add("failed");
				answer.textContent = err.name === "AbortError" ? "Stopped." : err.message;
			}
		}
		finally {
			clearInterval(tick);
			liveEl.textContent = "";
			statusEl.textContent = "idle";
			running = null;
			sendBtn.replaceChildren(icon("send"));
			sendBtn.classList.remove("hot");
			input.focus();
		}
	}

	function confirmCard(d) {
		const card = h("div", { class: "ask" },
			h("div", { class: "q" }, `${d.agent || spec.name} wants to run ${d.tool}`),
			h("pre", {}, pretty(d.arguments)));
		const answer = async (approved) => {
			card.querySelectorAll("button").forEach((b) => (b.disabled = true));
			try {
				const r = await api.post(`/confirmations/${d.id}`, { approved });
				card.append(h("div", { class: "small" }, approved ? "Done: " : "Declined. ", h("span", { class: "mono" }, String(r.result ?? ""))));
			}
			catch (e) { toast(e.message, true); }
		};
		card.append(h("div", { class: "row" },
			h("button", { class: "btn primary", onclick: () => answer(true) }, icon("approve"), "Approve"),
			h("button", { class: "btn", onclick: () => answer(false) }, "Decline")));
		return card;
	}

	function approveCard(d) {
		const comment = h("input", { class: "input", placeholder: "A note for the next step (optional)" });
		const card = h("div", { class: "ask" },
			h("div", { class: "q" }, d.question || "Continue?"),
			d.content ? h("pre", {}, d.content) : null,
			comment);
		const answer = async (approved) => {
			card.querySelectorAll("button, input").forEach((b) => (b.disabled = true));
			try { await api.post(`/approvals/${d.id}`, { approved, comment: comment.value }); }
			catch (e) { toast(e.message, true); }
		};
		card.append(h("div", { class: "row" },
			h("button", { class: "btn primary", onclick: () => answer(true) }, icon("approve"), "Approve"),
			h("button", { class: "btn danger", onclick: () => answer(false) }, "Stop here")));
		return card;
	}

	const el = h("div", { class: "play" }, chat, stage);
	setTimeout(() => { drawBench(); input.focus(); }, 0);
	return { el, cleanup: () => { timers.forEach(clearInterval); running?.controller.abort(); } };
}

function pretty(args) {
	try { return JSON.stringify(JSON.parse(args), null, 2); } catch { return String(args ?? ""); }
}

function picker(o) {
	const tile = (kind, name, sub, chips) => h("a", { class: "tile", href: `#/play/${kind}/${encodeURIComponent(name)}` },
		h("div", { class: "row" }, swatch(kind === "flow" ? "flow" : "agent"), h("h3", {}, name)),
		h("p", {}, sub || ""), h("div", { class: "chips" }, chips.map((c) => h("span", { class: "chip" }, c))));
	return h("div", { class: "page" },
		h("div", { class: "page-head" }, h("h1", {}, "Playground"), h("div", { class: "grow" })),
		h("p", { class: "muted" }, "Pick an agent to talk to, or a flow to run. You will see every model call, tool and hand-off as it happens."),
		h("h4", { class: "eyebrow" }, "Agents"),
		h("div", { class: "grid-cards" }, o.agents.map((a) => tile("agent", a.name, a.description, [a.models.chat, ...(a.tools || []), ...(a.team || [])]))),
		h("h4", { class: "eyebrow", style: { marginTop: "24px" } }, "Flows"),
		o.flows.length ? h("div", { class: "grid-cards" }, o.flows.map((f) => tile("flow", f.name, f.description, f.steps.map((s) => s.agent || s.type))))
			: h("div", { class: "empty" }, "No flows yet. ", h("a", { href: "#/flow/new" }, "Build one")));
}
