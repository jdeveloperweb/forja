// The workbench canvas: blocks on a mat, wired together, that glow while the agent uses them.
// One component for building an agent, building a flow, and watching a run.
import { h, swatch, icon } from "./ui.js";

const SVG = "http://www.w3.org/2000/svg";

export function createCanvas(opts = {}) {
	const { editable = true, onDrop, onSelect, onMove, onConnect, onRemove, hint } = opts;
	const wrap = h("div", { class: "canvas-wrap" });
	const board = h("div", { class: "canvas" });
	const svg = document.createElementNS(SVG, "svg");
	svg.classList.add("wires");
	board.append(svg);
	wrap.append(board);
	let hintEl = hint ? h("div", { class: "canvas-hint" }, hint) : null;
	if (hintEl) wrap.append(hintEl);

	let nodes = [];
	let wires = [];
	const els = new Map();
	const heat = new Map();
	const wireHeat = new Map();
	let selected = null;
	let scale = 1; // the board shrinks to fit the view; positions stay in board units

	// ---- drop from the palette ----
	if (editable && onDrop) {
		wrap.addEventListener("dragover", (e) => {
			if ([...e.dataTransfer.types].includes("application/x-forja")) {
				e.preventDefault();
				wrap.classList.add("drop");
			}
		});
		wrap.addEventListener("dragleave", () => wrap.classList.remove("drop"));
		wrap.addEventListener("drop", (e) => {
			wrap.classList.remove("drop");
			const raw = e.dataTransfer.getData("application/x-forja");
			if (!raw) return;
			e.preventDefault();
			const r = board.getBoundingClientRect();
			onDrop(JSON.parse(raw), Math.round((e.clientX - r.left) / scale - 90), Math.round((e.clientY - r.top) / scale - 24));
		});
	}
	wrap.addEventListener("pointerdown", (e) => {
		if (e.target === wrap || e.target === board || e.target === svg) select(null);
	});

	function setGraph(graph) {
		nodes = graph.nodes;
		wires = graph.wires || [];
		for (const el of els.values()) el.remove();
		els.clear();
		for (const n of nodes) {
			const el = renderNode(n);
			els.set(n.id, el);
			board.append(el);
		}
		if (hintEl) hintEl.classList.toggle("hidden", nodes.length > 1 || !editable);
		requestAnimationFrame(layout);
	}

	function renderNode(n) {
		const el = h("div", {
			class: "node" + (n.core ? " agent-core" : "") + (n.id === selected ? " sel" : ""),
			style: { left: n.x + "px", top: n.y + "px" },
			"data-id": n.id,
			tabindex: 0,
		},
			h("div", { class: "hd" }, swatch(n.kind), h("div", { style: { minWidth: 0 } }, h("div", { class: "kd" }, n.label || n.kind), h("div", { class: "nm" }, n.title))),
			n.body ? h("div", { class: "bd" }, n.body) : null,
			h("div", { class: "heat" }),
		);
		if (n.ports?.in) el.append(h("span", { class: "port in" }));
		if (n.ports?.out) {
			const out = h("span", { class: "port out", title: "Drag to the next step" });
			el.append(out);
			if (editable && onConnect) out.addEventListener("pointerdown", (e) => startWire(e, n));
		}
		if (editable && onRemove && !n.core) {
			el.append(h("button", { class: "x", title: "Remove", onclick: (e) => { e.stopPropagation(); onRemove(n.id); } }, icon("x")));
		}
		el.addEventListener("click", () => select(n.id));
		el.addEventListener("keydown", (e) => {
			if (e.key === "Enter") select(n.id);
			if ((e.key === "Delete" || e.key === "Backspace") && editable && onRemove && !n.core) onRemove(n.id);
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
		if (Math.abs(bx - ax) * 0.6 >= Math.abs(by - ay)) return bx > ax ? ["right", "left"] : ["left", "right"];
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
		svg.querySelectorAll("path.wire").forEach((p) => p.remove());
		for (const w of wires) {
			if (!els.has(w.from) || !els.has(w.to)) continue;
			const [sa, sb] = w.flow ? ["right", "left"] : sides(w.from, w.to);
			const a = anchor(w.from, sa), b = anchor(w.to, sb);
			const p = document.createElementNS(SVG, "path");
			p.setAttribute("d", curve(a.x, a.y, b.x, b.y, sa === "top" || sa === "bottom"));
			p.classList.add("wire");
			const state = wireHeat.get(w.from + ">" + w.to) || wireHeat.get(w.to + ">" + w.from);
			if (state) p.classList.add(state);
			svg.append(p);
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
		board.style.width = maxX + 80 + "px";
		board.style.height = maxY + 80 + "px";
		svg.setAttribute("width", maxX + 80);
		svg.setAttribute("height", maxY + 80);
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
		el.classList.remove("hot", "done", "failed");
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
		for (const el of els.values()) el.classList.remove("hot", "done", "failed");
		drawWires();
	}

	function center(id) {
		const el = els.get(id);
		if (!el) return;
		wrap.scrollTo({ left: (el.offsetLeft + el.offsetWidth / 2) * scale - wrap.clientWidth / 2, top: (el.offsetTop + el.offsetHeight / 2) * scale - wrap.clientHeight / 2, behavior: "smooth" });
	}

	let lastW = 0;
	new ResizeObserver(() => { if (wrap.clientWidth !== lastW) { lastW = wrap.clientWidth; layout(); } }).observe(wrap);
	return { el: wrap, setGraph, select, heat: setHeat, wireHeat: setWireHeat, clearHeat, center, layout };
}

/**
 * Places the blocks of an agent around it: models above, memory on the left, tools and MCP
 * on the right, knowledge and team below.
 */
export function agentLayout(blocks, width) {
	const W = Math.max(width || 900, 760);
	const cx = Math.round(W / 2 - 115), cy = 250;
	const groups = { top: [], left: [], right: [], bottom: [] };
	for (const b of blocks) {
		const side = b.kind === "model" || b.kind === "vision" ? "top"
			: b.kind === "memory" ? "left"
				: b.kind === "tools" || b.kind === "mcp" ? "right" : "bottom";
		groups[side].push(b);
	}
	const placed = [];
	groups.top.forEach((b, i) => placed.push({ ...b, x: spread(i, groups.top.length, cx + 22, 200), y: 30 }));
	groups.left.forEach((b, i) => placed.push({ ...b, x: Math.max(10, cx - 260), y: cy - 20 + i * 110 }));
	groups.right.forEach((b, i) => placed.push({ ...b, x: cx + 300 + Math.floor(i / 4) * 210, y: 150 + (i % 4) * 96 }));
	groups.bottom.forEach((b, i) => placed.push({ ...b, x: spread(i, groups.bottom.length, cx + 22, 200), y: cy + 210 }));
	return { core: { x: cx, y: cy }, blocks: placed };
}

function spread(i, n, center, gap) {
	return Math.max(10, Math.round(center - ((n - 1) * gap) / 2 + i * gap));
}
