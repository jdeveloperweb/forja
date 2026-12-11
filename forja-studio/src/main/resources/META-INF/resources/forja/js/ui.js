import { tExact, t as tr } from "./i18n.js";
import { can, role, ROLE_LABEL } from "./access.js";

// Tiny DOM helpers and the icon set (stroke icons, 24px grid).
// need: "editor" (or approver, admin) on a button: greyed out with a hint for a role below it.
export function h(tag, attrs = {}, ...children) {
	const el = document.createElement(tag);
	for (const [k, v] of Object.entries(attrs || {})) {
		if (v === undefined || v === null || v === false || k === "need") continue;
		if (k === "class") el.className = v;
		else if (k === "style" && typeof v === "object") { for (const [sk, sv] of Object.entries(v)) { if (sk.startsWith("--")) el.style.setProperty(sk, sv); else el.style[sk] = sv; } }
		else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
		else if (k === "html") el.innerHTML = v;
		else el.setAttribute(k, v === true ? "" : (k === "placeholder" || k === "title" || k === "aria-label") ? tExact(v) : v);
	}
	for (const c of children.flat(Infinity)) {
		if (c === undefined || c === null || c === false) continue;
		el.append(c instanceof Node ? c : document.createTextNode(typeof c === "string" ? tExact(c) : String(c)));
	}
	if (attrs && attrs.need && !can(attrs.need)) lock(el, attrs.need);
	return el;
}

/** What a role below `need` sees: the control is there, greyed out, and says why. */
export function lock(el, need) {
	el.classList.add("us-locked");
	el.setAttribute("aria-disabled", "true");
	el.title = tr(`Your role (${tExact(ROLE_LABEL[role()])}) cannot do this: it needs ${tExact(ROLE_LABEL[need])}`);
	if ("disabled" in el) el.disabled = true;
	if (el.tagName === "A") el.removeAttribute("href");
	el.addEventListener("click", (e) => { e.preventDefault(); e.stopImmediatePropagation(); }, true);
	return el;
}

const P = {
	model: '<rect x="6" y="6" width="12" height="12" rx="2"/><path d="M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4"/>',
	memory: '<path d="M12 3c-3 0-5 2-5 4.5-2 .5-3 2-3 4s1 3.5 3 4c0 2.5 2 4.5 5 4.5s5-2 5-4.5c2-.5 3-2 3-4s-1-3.5-3-4C17 5 15 3 12 3z"/><path d="M12 3v18"/>',
	tools: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.2L3 17.8V21h3.2l6.3-6.3a4 4 0 0 0 5.2-5.4l-2.6 2.6-2.4-.6-.6-2.4z"/>',
	mcp: '<path d="M9 2v6M15 2v6M7 8h10v4a5 5 0 0 1-10 0z"/><path d="M12 17v5"/>',
	knowledge: '<path d="M4 4h6a2 2 0 0 1 2 2v14a2 2 0 0 0-2-2H4z"/><path d="M20 4h-6a2 2 0 0 0-2 2v14a2 2 0 0 1 2-2h6z"/>',
	team: '<circle cx="9" cy="8" r="3.2"/><path d="M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6"/><circle cx="17" cy="9" r="2.5"/><path d="M16 14.2c2.8.4 5 2.8 5 5.8"/>',
	vision: '<path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
	agent: '<rect x="4" y="7" width="16" height="12" rx="3"/><path d="M12 3v4M9 12h.01M15 12h.01M9 16h6"/>',
	approve: '<path d="M20 6 9 17l-5-5"/>',
	parallel: '<path d="M4 6h5l6 6-6 6H4M15 12h5"/>',
	flow: '<circle cx="5" cy="6" r="2"/><circle cx="19" cy="18" r="2"/><path d="M7 6h6a4 4 0 0 1 0 8h-2a4 4 0 0 0 0 8"/>',
	play: '<path d="M7 4l13 8-13 8z"/>',
	metrics: '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/>',
	crivo: '<path d="M3 5h18l-7 8v6l-4 2v-8z"/>',
	data: '<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"/>',
	bench: '<path d="M3 10h18M5 10v10M19 10v10M8 10V6h8v4"/>',
	plus: '<path d="M12 5v14M5 12h14"/>',
	x: '<path d="M6 6l12 12M18 6 6 18"/>',
	send: '<path d="M4 12 20 4l-6 16-3-7z"/>',
	clip: '<path d="M20 11.5 12 19.5a5 5 0 0 1-7-7l8.5-8.5a3.3 3.3 0 0 1 4.7 4.7L9.7 17.2a1.7 1.7 0 0 1-2.4-2.4L15 7"/>',
	route: '<path d="M6 3v12a3 3 0 0 0 3 3h9M15 15l3 3-3 3"/>',
	spark: '<path d="M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.5 2.5M15.5 15.5 18 18M6 18l2.5-2.5M15.5 8.5 18 6"/>',
	wrench: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.2L3 17.8V21h3.2l6.3-6.3a4 4 0 0 0 5.2-5.4l-2.6 2.6-2.4-.6-.6-2.4z"/>',
	stop: '<rect x="6" y="6" width="12" height="12" rx="2"/>',
	trash: '<path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/>',
	save: '<path d="M5 3h11l3 3v15H5z"/><path d="M8 3v6h8M8 21v-7h8v7"/>',
	key: '<circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M17 6l3 3M15 8l2 2"/>',
	plug: '<path d="M9 2v6M15 2v6M6 8h12v3a6 6 0 0 1-12 0z"/><path d="M12 17v5"/>',
	search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>',
	sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/>',
	moon: '<path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"/>',
	globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.5 3.8 5.5 3.8 9s-1.3 6.5-3.8 9c-2.5-2.5-3.8-5.5-3.8-9S9.5 5.5 12 3z"/>',
	arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
	clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
	audit: '<path d="M9 3h6v3H9z"/><path d="M7 4.5H5V21h14V4.5h-2"/><path d="M8.5 11h7M8.5 15h4.5"/>',
	fire: '<path d="M12 22c4 0 7-3 7-7 0-5-5-8-5-12-3 2-4 5-4 7-1-1-2-2-2-4-2 2-3 5-3 9 0 4 3 7 7 7z"/>',
};

export function icon(name) {
	const span = document.createElement("span");
	span.innerHTML = `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${P[name] || P.spark}</svg>`;
	return span.firstChild;
}

export const COLORS = {
	model: "var(--c-model)", vision: "var(--c-vision)", memory: "var(--c-memory)", tools: "var(--c-tools)",
	mcp: "var(--c-mcp)", knowledge: "var(--c-knowledge)", team: "var(--c-team)", agent: "var(--c-agent)",
	approve: "var(--c-approve)", parallel: "var(--c-team)", flow: "var(--c-agent)",
};

/** A tinted square with the icon of a kind of part: the color says what the part is. */
export function swatch(kind, size) {
	const el = h("span", { class: "ic", style: { "--k": COLORS[kind] || "var(--ink)" } }, icon(kind === "parallel" ? "parallel" : kind));
	if (size) Object.assign(el.style, { width: size + "px", height: size + "px" });
	return el;
}

/** The Forja mark: an anvil-shaped block with a hot spot. */
export function mark() {
	const span = document.createElement("span");
	span.innerHTML = '<svg class="mark" viewBox="0 0 32 32" aria-hidden="true"><rect x="1" y="1" width="30" height="30" rx="8" fill="#1f2328"/><path d="M7 11h18v3c-3 0-5 1.5-5 4v3h3v3H9v-3h3v-3c0-2.5-2-4-5-4z" fill="#e9ecef"/><circle cx="21" cy="8" r="3" fill="#ffb547"/><circle cx="21" cy="8" r="5.5" fill="#f0561d" opacity=".25"/></svg>';
	return span.firstChild;
}

export function toast(message, bad) {
	const el = h("div", { class: "toast" + (bad ? " bad" : "") }, message);
	document.body.append(el);
	setTimeout(() => el.remove(), bad ? 6000 : 2600);
}

export function fmtMs(ms) {
	if (ms === undefined || ms === null) return "–";
	if (ms < 1000) return `${Math.round(ms)} ms`;
	if (ms < 60000) return `${(ms / 1000).toFixed(1)} s`;
	return `${Math.floor(ms / 60000)} min ${Math.round((ms % 60000) / 1000)} s`;
}

export function fmtBytes(b) {
	return b > 1e9 ? `${(b / 1e9).toFixed(1)} GB` : `${Math.round(b / 1e6)} MB`;
}

export function debounce(fn, ms) {
	let t;
	return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); };
}

export function modal(content) {
	const bg = h("div", { class: "modal-bg", onclick: (e) => { if (e.target === bg) bg.remove(); } },
		h("div", { class: "card pad modal" }, content));
	document.body.append(bg);
	return () => bg.remove();
}
