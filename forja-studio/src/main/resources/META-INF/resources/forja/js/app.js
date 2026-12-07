// Forja Studio: shell, routing and shared state.
import { t as tr, lang, setLang, LANGS } from "./i18n.js";
import { api } from "./api.js";
import { h, icon } from "./ui.js";
import { homeView } from "./views/home.js";
import { agentView } from "./views/agent.js";
import { flowView } from "./views/flow.js";
import { playView } from "./views/play.js";
import { metricsView, memoryView, knowledgeView, crivoView, modelsView, dataView } from "./views/pages.js";

export const store = { overview: null };

export async function refresh() {
	store.overview = await api.get("/overview");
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
	["#/", "bench", "Workbench"],
	["#/play", "play", "Playground"],
	["#/crivo", "crivo", "Crivo"],
	["#/metrics", "metrics", "Metrics"],
	["#/memory", "memory", "Memory"],
	["#/knowledge", "knowledge", "Knowledge"],
	["#/models", "model", "Models"],
	["#/data", "data", "Data"],
];

function renderNav(hash) {
	const nav = document.getElementById("nav");
	nav.innerHTML = "";
	for (const [href, ic, label] of NAV) {
		const on = href === "#/" ? hash === "#/" || hash.startsWith("#/agent") || hash.startsWith("#/flow") : hash.startsWith(href);
		nav.append(h("a", { href, class: on ? "on" : "" }, icon(ic), label));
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
	const params = new URLSearchParams(hash.split("?")[1] || "");
	const clean = (s) => (s || "").split("?")[0];
	let view;
	switch (clean(page)) {
		case "": view = homeView(); break;
		case "agent": view = agentView(decodeURIComponent(clean(a)), params); break;
		case "flow": view = flowView(decodeURIComponent(clean(a))); break;
		case "play": view = playView(clean(a), decodeURIComponent(clean(b))); break;
		case "crivo": view = crivoView(decodeURIComponent(clean(a))); break;
		case "metrics": view = metricsView(); break;
		case "memory": view = memoryView(decodeURIComponent(clean(a))); break;
		case "knowledge": view = knowledgeView(decodeURIComponent(clean(a))); break;
		case "models": view = modelsView(); break;
		case "data": view = dataView(); break;
		default: view = homeView();
	}
	const v = await view;
	main.append(v.el || v);
	cleanup = v.cleanup || null;
}

setLang(lang);
window.addEventListener("hashchange", route);
document.getElementById("menu").addEventListener("click", () => document.getElementById("side").classList.toggle("open"));
route();
