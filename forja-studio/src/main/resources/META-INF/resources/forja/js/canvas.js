// The workbench canvas: parts on a mat, wired together, that glow while the agent uses them.
// One component for building an agent, building a flow, and watching a run.
import { h, swatch, icon, COLORS } from "./ui.js";

const SVG = "http://www.w3.org/2000/svg";
const DRAG = "application/x-forja";
let wireSeq = 0;

/** Marks a palette element as draggable onto a canvas. The kind lights up the sockets that take it. */
export function draggable(el, payload, kind) {
	el.setAttribute("draggable", "true");
	el.addEventListener("dragstart", (e) => {
		e.dataTransfer.setData(DRAG, JSON.stringify(payload));
		e.dataTransfer.setData(`${DRAG}-${kind}`, "1");
		e.dataTransfer.effectAllowed = "copy";
	});
	return el;
}

export function createCanvas(opts = {}) {
	const { editable = true, onDrop, onSelect, onMove, onConnect, onRemove, onSocket, hint } = opts;
	const wrap = h("div", { class: "canvas-wrap" });
	const board = h("div", { class: "canvas" });
	const svg = document.createElementNS(SVG, "svg");
	svg.classList.add("wires");
	board.append(svg);
	wrap.append(board);
	const hintEl = hint ? h("div", { class: "canvas-hint" }, hint) : null;
	if (hintEl) wrap.append(hintEl);

	let nodes = [];
	let wires = [];
	let zones = [];
	const els = new Map();
	const zoneEls = [];
	const heat = new Map();
	const wireHeat = new Map();
	let selected = null;
	let scale = 1; // the board shrinks to fit the view; positions stay in board units

	// ---- drop from the palette ----
	if (editable && onDrop) {
		const kindOf = (e) => [...e.dataTransfer.types].map((t) => t.match(/^application\/x-forja-(.+)$/)?.[1]).find(Boolean);
		let depth = 0;
		wrap.addEventListener("dragenter", (e) => {
			if (![...e.dataTransfer.types].includes(DRAG)) return;
			depth++;
			const kind = kindOf(e);
			wrap.classList.add("dragging");
			for (const n of nodes) if (n.socket) els.get(n.id)?.classList.toggle("fits", (n.accepts || []).includes(kind));
		});
		wrap.addEventListener("dragover", (e) => {
			if ([...e.dataTransfer.types].includes(DRAG)) { e.preventDefault(); e.dataTransfer.dropEffect = "copy"; wrap.classList.add("drop"); }
		});
		const end = () => { depth = 0; wrap.classList.remove("drop", "dragging"); };
		wrap.addEventListener("dragleave", () => { if (--depth <= 0) end(); });
		wrap.addEventListener("drop", (e) => {
			end();
			const raw = e.dataTransfer.getData(DRAG);
			if (!raw) return;
			e.preventDefault();
			const r = board.getBoundingClientRect();
			onDrop(JSON.parse(raw), Math.round((e.clientX - r.left) / scale - 100), Math.round((e.clientY - r.top) / scale - 26));
		});
	}
	wrap.addEventListener("pointerdown", (e) => {
		if (e.target === wrap || e.target === board || e.target === svg) select(null);
	});

	function setGraph(graph) {
		nodes = graph.nodes;
		wires = graph.wires || [];
		zones = graph.zones || [];
		for (const el of els.values()) el.remove();
		els.clear();
		zoneEls.splice(0).forEach((z) => z.remove());
		for (const z of zones) {
			const el = h("div", { class: "zone", style: { left: z.x + "px", top: z.y + "px" } }, z.title, z.text ? h("small", {}, z.text) : null);
			zoneEls.push(el);
			board.append(el);
		}
		for (const n of nodes) {
			const el = renderNode(n);
			els.set(n.id, el);
			board.append(el);
		}
		if (hintEl) hintEl.classList.toggle("hidden", !editable || nodes.filter((n) => !n.socket && !n.core).length > 0);
		requestAnimationFrame(layout);
	}

	function renderNode(n) {
		const el = h("div", {
			class: "node kind-" + n.kind + (n.core ? " agent-core" : "") + (n.socket ? " socket" : "") + (n.id === selected ? " sel" : ""),
			style: { left: n.x + "px", top: n.y + "px", "--k": COLORS[n.kind] || "var(--ink)" },
			"data-id": n.id,
			tabindex: 0,
			role: "button",
		},
			n.order ? h("span", { class: "order" }, n.order) : null,
			h("div", { class: "hd" }, n.socket ? h("span", { class: "ic" }, icon("plus")) : swatch(n.kind),
				h("div", { style: { minWidth: 0 } }, n.label ? h("div", { class: "kd" }, n.label) : null, h("div", { class: "nm" }, n.title))),
			n.body ? h("div", { class: "bd" }, n.body) : null,
			n.extra || null,
		);
		if (n.ports?.in) el.append(h("span", { class: "port in" }));
		if (n.ports?.out) {
			const out = h("span", { class: "port out", title: "Drag to the next step" });
			el.append(out);
			if (editable && onConnect) out.addEventListener("pointerdown", (e) => startWire(e, n));
		}
		if (editable && onRemove && !n.core && !n.socket) {
			el.append(h("button", { class: "x", title: "Remove", "aria-label": "Remove", onclick: (e) => { e.stopPropagation(); onRemove(n.id); } }, icon("x")));
		}
		el.addEventListener("click", () => (n.socket ? onSocket?.(n) : select(n.id)));
		el.addEventListener("keydown", (e) => {
			if (e.key === "Enter") (n.socket ? onSocket?.(n) : select(n.id));
			if ((e.key === "Delete" || e.key === "Backspace") && editable && onRemove && !n.core && !n.socket) onRemove(n.id);
		});
		if (editable && n.movable) dragNode(el, n);
		const state = heat.get(n.id);
		if (state) el.classList.add(state);
		return el;
	}

	function dragNode(el, n) {
		el.querySelector(".hd").addEventListener("pointerdown", (e) => {
			if (e.button !== 0) return;
			const sx = e.clientX, sy = e.clientY, ox = n.x, oy = n.y;
			let moved = false;
			const move = (ev) => {
				const dx = (ev.clientX - sx) / scale, dy = (ev.clientY - sy) / scale;
				if (!moved && Math.abs(dx) + Math.abs(dy) < 4) return;
				moved = true;
				n.x = Math.max(0, ox + dx);
				n.y = Math.max(0, oy + dy);
				el.style.left = n.x + "px";
				el.style.top = n.y + "px";
				drawWires();
			};
			const up = () => {
				window.removeEventListener("pointermove", move);
				window.removeEventListener("pointerup", up);
				if (moved && onMove) onMove(n.id, n.x, n.y);
			};
			window.addEventListener("pointermove", move);
			window.addEventListener("pointerup", up);
		});
	}

	function startWire(e, from) {
		e.stopPropagation();
		e.preventDefault();
		const ghost = document.createElementNS(SVG, "path");
		ghost.classList.add("ghost-wire");
		svg.append(ghost);
		const a = anchor(from.id, "right");
		const r = board.getBoundingClientRect();
		const move = (ev) => {
			const bx = (ev.clientX - r.left) / scale, by = (ev.clientY - r.top) / scale;
			ghost.setAttribute("d", curve(a.x, a.y, bx, by));
		};
		const up = (ev) => {
			window.removeEventListener("pointermove", move);
			window.removeEventListener("pointerup", up);
			ghost.remove();
			const target = document.elementFromPoint(ev.clientX, ev.clientY)?.closest(".node");
			if (target && target.dataset.id !== from.id) onConnect(from.id, target.dataset.id);
		};
		window.addEventListener("pointermove", move);
		window.addEventListener("pointerup", up);
	}

	function anchor(id, side) {
		const el = els.get(id);
		const x = el.offsetLeft, y = el.offsetTop, w = el.offsetWidth, hgt = el.offsetHeight;
		switch (side) {
			case "left": return { x, y: y + hgt / 2 };
			case "right": return { x: x + w, y: y + hgt / 2 };
			case "top": return { x: x + w / 2, y };
			default: return { x: x + w / 2, y: y + hgt };
		}
	}

	function sides(fromId, toId) {
		const a = els.get(fromId), b = els.get(toId);
		const ax = a.offsetLeft + a.offsetWidth / 2, ay = a.offsetTop + a.offsetHeight / 2;
		const bx = b.offsetLeft + b.offsetWidth / 2, by = b.offsetTop + b.offsetHeight / 2;
		// beside the core, or clearly to its side: wire horizontally
		if (Math.abs(bx - ax) > (a.offsetWidth + b.offsetWidth) / 2 + 10 && Math.abs(bx - ax) * 0.5 >= Math.abs(by - ay) * 0.3) return bx > ax ? ["right", "left"] : ["left", "right"];
		return by > ay ? ["bottom", "top"] : ["top", "bottom"];
	}

	function curve(x1, y1, x2, y2, vertical) {
		if (vertical) {
			const dy = Math.max(30, Math.abs(y2 - y1) / 2);
			return `M${x1},${y1} C${x1},${y1 + Math.sign(y2 - y1 || 1) * dy} ${x2},${y2 - Math.sign(y2 - y1 || 1) * dy} ${x2},${y2}`;
		}
		const dx = Math.max(40, Math.abs(x2 - x1) / 2);
		const dir = Math.sign(x2 - x1 || 1);
		return `M${x1},${y1} C${x1 + dir * dx},${y1} ${x2 - dir * dx},${y2} ${x2},${y2}`;
	}

	function drawWires() {
		svg.querySelectorAll(".wire, .spark").forEach((p) => p.remove());
		for (const w of wires) {
			if (!els.has(w.from) || !els.has(w.to)) continue;
			const [sa, sb] = w.flow ? ["right", "left"] : w.wrap ? ["bottom", "top"] : sides(w.from, w.to);
			const a = anchor(w.from, sa), b = anchor(w.to, sb);
			const p = document.createElementNS(SVG, "path");
			const id = "w" + ++wireSeq;
			p.setAttribute("id", id);
			p.setAttribute("d", curve(a.x, a.y, b.x, b.y, sa === "top" || sa === "bottom"));
			p.classList.add("wire");
			if (w.dashed) p.setAttribute("stroke-dasharray", "4 5");
			const state = wireHeat.get(w.from + ">" + w.to) || wireHeat.get(w.to + ">" + w.from);
			if (state) p.classList.add(state);
			svg.append(p);
			if (state === "hot") {
				// a spark runs along the wire while the part is in use
				const reverse = wireHeat.has(w.to + ">" + w.from) && !wireHeat.has(w.from + ">" + w.to);
				for (const delay of [0, 0.45]) {
					const c = document.createElementNS(SVG, "circle");
					c.setAttribute("r", "3.5");
					c.classList.add("spark");
					const m = document.createElementNS(SVG, "animateMotion");
					m.setAttribute("dur", "0.9s");
					m.setAttribute("begin", delay + "s");
					m.setAttribute("repeatCount", "indefinite");
					if (reverse) { m.setAttribute("keyPoints", "1;0"); m.setAttribute("keyTimes", "0;1"); m.setAttribute("calcMode", "linear"); }
					const mp = document.createElementNS(SVG, "mpath");
					mp.setAttribute("href", "#" + id);
					m.append(mp);
					c.append(m);
					svg.append(c);
				}
			}
		}
	}

	function layout() {
		let maxX = 0, maxY = 0;
		for (const el of els.values()) {
			maxX = Math.max(maxX, el.offsetLeft + el.offsetWidth);
			maxY = Math.max(maxY, el.offsetTop + el.offsetHeight);
		}
		const avail = wrap.clientWidth - 8;
		scale = avail > 0 ? Math.max(0.5, Math.min(1, avail / (maxX + 40))) : 1;
		board.style.zoom = scale;
		board.style.width = maxX + 60 + "px";
		board.style.height = maxY + 60 + "px";
		svg.setAttribute("width", maxX + 60);
		svg.setAttribute("height", maxY + 60);
		drawWires();
	}

	function select(id) {
		selected = id;
		for (const [nid, el] of els) el.classList.toggle("sel", nid === id);
		if (onSelect) onSelect(id);
	}

	function setHeat(id, state) {
		if (state) heat.set(id, state); else heat.delete(id);
		const el = els.get(id);
		if (!el) return;
		el.classList.remove("hot", "done", "failed", "wait");
		if (state) el.classList.add(state);
	}

	function setWireHeat(from, to, state) {
		const key = from + ">" + to;
		if (state) wireHeat.set(key, state); else wireHeat.delete(key);
		drawWires();
	}

	function clearHeat() {
		heat.clear();
		wireHeat.clear();
		for (const el of els.values()) el.classList.remove("hot", "done", "failed", "wait");
		drawWires();
	}

	function center(id) {
		const el = els.get(id);
		if (!el) return;
		wrap.scrollTo({ left: (el.offsetLeft + el.offsetWidth / 2) * scale - wrap.clientWidth / 2, top: (el.offsetTop + el.offsetHeight / 2) * scale - wrap.clientHeight / 2, behavior: "smooth" });
	}

	function element(id) { return els.get(id); }

	let lastW = 0;
	new ResizeObserver(() => { if (wrap.clientWidth !== lastW) { lastW = wrap.clientWidth; layout(); } }).observe(wrap);
	return { el: wrap, setGraph, select, heat: setHeat, wireHeat: setWireHeat, clearHeat, center, layout, element };
}

/**
 * The anatomy of an agent: its brain above, memory and knowledge on the left, its hands
 * (tools, MCP) on the right, its team below. Each region keeps an empty socket that says
 * what it is for, so the board explains the agent while you build it.
 */
export const REGIONS = {
	brain: { title: "Brain", text: "the models that think. One drives, others route, reason or see.", accepts: ["model", "vision"] },
	memory: { title: "Memory", text: "what it keeps between messages, and what it looks up in your documents.", accepts: ["memory", "knowledge"] },
	hands: { title: "Hands", text: "what it can do in the world: your code's tools and MCP servers.", accepts: ["tools", "mcp"] },
	team: { title: "Team", text: "other agents it hands work to.", accepts: ["team"] },
};

export function agentLayout(blocks, width, sockets = true) {
	const NODE = 214, GAP = 22;
	const W = Math.max(width || 1000, 900);
	const perRow = Math.max(3, Math.floor((W - 40) / (NODE + GAP)));
	const groups = { brain: [], memory: [], hands: [], team: [] };
	for (const b of blocks) {
		const region = b.kind === "model" || b.kind === "vision" ? "brain"
			: b.kind === "memory" || b.kind === "knowledge" ? "memory"
				: b.kind === "tools" || b.kind === "mcp" ? "hands" : "team";
		groups[region].push(b);
	}
	if (sockets) {
		const socket = (region, label) => ({ id: "socket:" + region, socket: true, kind: REGIONS[region].accepts[0], accepts: REGIONS[region].accepts, region, title: label });
		groups.brain.push(socket("brain", "Add a model"));
		groups.memory.push(socket("memory", "Add memory or documents"));
		groups.hands.push(socket("hands", "Add a tool"));
		groups.team.push(socket("team", "Add a teammate"));
	}
	const placed = [];
	// a centred row that wraps when it is wider than the bench
	const row = (list, y) => list.forEach((b, i) => {
		const n = Math.min(perRow, list.length - Math.floor(i / perRow) * perRow);
		placed.push({ ...b, x: Math.max(20, Math.round(W / 2 - ((n * (NODE + GAP) - GAP) / 2) + (i % perRow) * (NODE + GAP))), y: y + Math.floor(i / perRow) * 96 });
	});
	row(groups.brain, 46);
	const shift = (Math.ceil(groups.brain.length / perRow) - 1) * 96;
	const cx = Math.round(W / 2 - 135), cy = 236 + shift;
	const leftX = Math.max(20, cx - NODE - 110), rightX = cx + 270 + 110;
	groups.memory.forEach((b, i) => placed.push({ ...b, x: leftX - Math.floor(i / 4) * (NODE + GAP), y: 196 + shift + (i % 4) * 112 }));
	groups.hands.forEach((b, i) => placed.push({ ...b, x: rightX + Math.floor(i / 4) * (NODE + GAP), y: 196 + shift + (i % 4) * 112 }));
	const bottom = Math.max(196 + shift + Math.min(4, Math.max(groups.memory.length, groups.hands.length)) * 112 + 30, cy + 290);
	row(groups.team, bottom);
	const zones = [
		{ x: W / 2 - 110, y: 8, title: REGIONS.brain.title },
		{ x: leftX, y: 166 + shift, title: REGIONS.memory.title },
		{ x: rightX, y: 166 + shift, title: REGIONS.hands.title },
		{ x: W / 2 - 110, y: bottom - 30, title: REGIONS.team.title },
	];
	return { core: { x: cx, y: cy }, blocks: placed, zones };
}
