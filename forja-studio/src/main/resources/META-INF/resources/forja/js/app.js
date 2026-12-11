// Forja Studio: shell, routing and shared state.
import { t as tr, lang, setLang, LANGS } from "./i18n.js";
import { api, onAuth } from "./api.js";
import { me, setMe, can } from "./access.js";
import { loginScreen, passwordScreen, meBox, usersView, auditView } from "./views/users.js";
import { h, icon, mark } from "./ui.js";
import { homeView, agentsView, flowsView } from "./views/home.js";
import { agentView } from "./views/agent.js";
import { flowView } from "./views/flow.js";
import { playView } from "./views/play.js";
import { metricsView, memoryView, knowledgeView, crivoView, dataView } from "./views/pages.js";
import { toolsView, toolView, modelsView } from "./views/kit.js";
import { integrateView } from "./views/integrate.js";
import { openPalette } from "./palette.js";
import { scriptView } from "./views/script.js";
import { triggersView } from "./views/triggers.js";

export const store = { overview: null };

export async function refresh() {
	store.overview = await api.get("/overview");
	if (store.overview.demo && !document.querySelector(".demo-banner")) {
		document.body.prepend(h("div", { class: "demo-banner" }, "Read-only demo: look around, nothing can be changed or run here. ",
			h("a", { href: "https://github.com/jdeveloperweb/forja", target: "_blank" }, "Run your own in one command ↗")));
	}
	const s = document.getElementById("status");
	const up = store.overview.ollama.reachable;
	s.innerHTML = "";
	s.append(h("span", { class: "dot " + (up ? "ok" : "bad") }), up ? tr(`Ollama · ${store.overview.models.length} models`) : tr("Ollama unreachable"),
		h("div", { class: "small", style: { marginTop: "4px", opacity: .7 } }, store.overview.ollama.url),
		h("div", { class: "ver" }, h("b", {}, "Forja 0.1"), " · Apache-2.0",
			h("span", { class: "langs" }, Object.entries(LANGS).map(([code, label]) => h("button", {
				class: code === lang ? "on" : "", title: code === "pt" ? "Português (Brasil)" : "English",
				onclick: () => { setLang(code); location.reload(); },
			}, label)))));
	return store.overview;
}

const NAV = [
	["Build"],
	["#/", "bench", "Workbench"],
	["#/agents", "agent", "Agents"],
	["#/flows", "flow", "Flows"],
	["#/tools", "tools", "Tools"],
	["#/play", "play", "Playground"],
	["#/triggers", "clock", "Triggers"],
	["Measure"],
	["#/crivo", "crivo", "Crivo"],
	["#/metrics", "metrics", "Metrics"],
	["What it knows"],
	["#/memory", "memory", "Memory"],
	["#/knowledge", "knowledge", "Knowledge"],
	["Run anywhere"],
	["#/models", "model", "Models & keys"],
	["#/integrations", "plug", "Integrations"],
	["#/data", "data", "Data"],
	["Team", null, null, "admin"],
	["#/users", "team", "Users", "admin"],
	["#/audit", "audit", "Audit trail", "admin"],
];

function renderNav(hash) {
	const nav = document.getElementById("nav");
	nav.innerHTML = "";
	for (const [href, ic, label, need] of NAV) {
		if (need === "admin" && !can("admin")) continue;
		if (!label) { nav.append(h("div", { class: "grp" }, href)); continue; }
		const on = href === "#/" ? hash === "#/" : href === "#/agents" ? hash.startsWith("#/agent") : href === "#/flows" ? hash.startsWith("#/flow")
			: href === "#/tools" ? hash.startsWith("#/tool") || hash.startsWith("#/script") : hash.startsWith(href);
		nav.append(h("a", { href, class: on ? "on" : "", title: tr(label) }, icon(ic), h("span", {}, label),
			href === "#/play" ? h("span", { class: "heat", id: "heat" }) : null));
	}
}

let cleanup = null;

async function route() {
	const hash = location.hash || "#/";
	renderNav(hash);
	document.getElementById("side").classList.remove("open");
	if (cleanup) { try { cleanup(); } catch { /* ignore */ } cleanup = null; }
	const main = document.getElementById("main");
	main.innerHTML = "";
	main.scrollTop = 0;
	if (!store.overview) {
		try { await refresh(); } catch (e) { main.append(h("div", { class: "page" }, h("div", { class: "empty" }, "The Studio API is not answering: " + e.message))); return; }
	}
	const [, page, a, b] = hash.split("/");
	document.body.classList.toggle("focus", ["agent", "flow"].includes((page || "").split("?")[0]) || (page === "play" && !!a));
	pulse();
	const params = new URLSearchParams(hash.split("?")[1] || "");
	const clean = (s) => (s || "").split("?")[0];
	let view;
	switch (clean(page)) {
		case "": view = homeView(); break;
		case "agents": view = agentsView(); break;
		case "flows": view = flowsView(); break;
		case "agent": view = agentView(decodeURIComponent(clean(a)), params); break;
		case "flow": view = flowView(decodeURIComponent(clean(a))); break;
		case "play": view = playView(clean(a), decodeURIComponent(clean(b))); break;
		case "crivo": view = crivoView(decodeURIComponent(clean(a))); break;
		case "metrics": view = metricsView(); break;
		case "memory": view = memoryView(decodeURIComponent(clean(a))); break;
		case "knowledge": view = knowledgeView(decodeURIComponent(clean(a))); break;
		case "models": view = modelsView(clean(a)); break;
		case "tools": view = toolsView(); break;
		case "tool": view = toolView(decodeURIComponent(clean(a)), params); break;
		case "integrations": case "connect": view = integrateView(); break;
		case "script": view = scriptView(decodeURIComponent(clean(a))); break;
		case "data": view = dataView(); break;
		case "triggers": view = triggersView(decodeURIComponent(clean(a))); break;
		case "users": view = usersView(); break;
		case "audit": view = auditView(); break;
		default: view = homeView();
	}
	const v = await view;
	main.append(v.el || v);
	cleanup = v.cleanup || null;
}

/** Lights the Playground in the menu while runs are going, wherever you are in the Studio. */
async function pulse() {
	if (!me.user || me.user.mustChange) return; // the login screen is up: nothing to light
	try {
		const live = await api.get("/runs/live");
		const el = document.getElementById("heat");
		if (el) { el.textContent = live.length ? String(live.length) : ""; el.classList.toggle("on", live.length > 0); el.title = live.map((r) => r.target).join(", "); }
	}
	catch { /* the API is down: the status says it */ }
}
setInterval(pulse, 5000);

// ---------- theme: follows the system until you pick one ----------
const THEME_KEY = "forja.theme";
export function applyTheme(t) {
	const theme = t || localStorage.getItem(THEME_KEY) || (matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");
	document.documentElement.dataset.theme = theme;
	return theme;
}
applyTheme();

setLang(lang);
document.querySelectorAll("[data-t]").forEach((e) => { e.textContent = tr(e.dataset.t); });
document.getElementById("theme").title = tr("Light / dark");
document.getElementById("brand").prepend(mark());
document.getElementById("find").addEventListener("click", () => openPalette());
document.getElementById("theme").addEventListener("click", () => {
	const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
	localStorage.setItem(THEME_KEY, next);
	applyTheme(next);
});
window.addEventListener("keydown", (e) => {
	if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); openPalette(); }
});
window.addEventListener("hashchange", route);
document.getElementById("menu").addEventListener("click", () => document.getElementById("side").classList.toggle("open"));

/** Who is here first: the login screen when the Studio asks for one, then the pages. */
async function start() {
	try { setMe(await api.get("/auth/me")); }
	catch { /* an older server or one that is down: the pages say it */ }
	onAuth.lost = (data) => {
		if (document.querySelector(".us-screen")) return;
		if (data?.code === "password-change") passwordScreen(true);
		else api.get("/auth/me").then((m) => { setMe(m); loginScreen(); }).catch(() => loginScreen());
	};
	if (!me.user && me.mode !== "open") { loginScreen(); return; }
	if (me.user?.mustChange) { passwordScreen(true); return; }
	const box = meBox();
	if (box) document.querySelector(".side .foot").before(box);
	route();
}
start();
