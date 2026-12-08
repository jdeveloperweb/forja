// What agents are built with: tools made without code, hosted models and their keys, and
// the ways to plug an agent into anything else.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, fmtMs, fmtBytes } from "../ui.js";
import { store, refresh } from "../app.js";

const enc = encodeURIComponent;
const copy = async (text, label) => { await navigator.clipboard.writeText(text).catch(() => null); toast(tr(`${label} copied`)); };

function head(eyebrow, title, lede, ...right) {
	return h("div", { class: "page-head" },
		h("div", { class: "grow" }, h("div", { class: "eyebrow" }, eyebrow), h("h1", {}, title), lede ? h("p", { class: "lede" }, lede) : null),
		...right);
}

// ================================================================ tools

/** Ready-made starting points: each one works as it is, so trying it teaches the shape. */
const TOOL_TEMPLATES = {
	weather: {
		label: "Weather now", hint: "Open-Meteo · no key",
		spec: { name: "weather", description: "Current weather at a place, from Open-Meteo. Give the latitude and longitude.", method: "GET",
			url: "https://api.open-meteo.com/v1/forecast?latitude={{latitude}}&longitude={{longitude}}&current=temperature_2m,wind_speed_10m,weather_code",
			params: [{ name: "latitude", type: "number", description: "Latitude of the place", required: true, example: "-23.55" },
				{ name: "longitude", type: "number", description: "Longitude of the place", required: true, example: "-46.63" }], pick: "current" },
	},
	cep: {
		label: "Brazilian address (CEP)", hint: "ViaCEP · no key",
		spec: { name: "cep", description: "The street, neighbourhood and city of a Brazilian postal code (CEP).", method: "GET",
			url: "https://viacep.com.br/ws/{{cep}}/json/",
			params: [{ name: "cep", type: "string", description: "The CEP, digits only", required: true, example: "01310100" }] },
	},
	github: {
		label: "GitHub repository", hint: "GitHub API · optional token",
		spec: { name: "github-repo", description: "Facts about a public GitHub repository: description, stars, language, open issues.", method: "GET",
			url: "https://api.github.com/repos/{{owner}}/{{repo}}",
			headers: { Accept: "application/vnd.github+json" },
			params: [{ name: "owner", type: "string", description: "User or organization", required: true, example: "spring-projects" },
				{ name: "repo", type: "string", description: "Repository name", required: true, example: "spring-ai" }], maxChars: 2500 },
	},
	webhook: {
		label: "Webhook (n8n, Zapier, Make)", hint: "POST · your URL",
		spec: { name: "send-to-webhook", description: "Sends a message to an automation webhook, which takes it from there.", method: "POST",
			url: "https://example.com/webhook/your-id",
			body: '{\n  "message": "{{message}}",\n  "source": "forja"\n}',
			params: [{ name: "message", type: "string", description: "What to send", required: true, example: "New lead: Ana, wants a demo" }] },
	},
	blank: { label: "Blank", hint: "Start from nothing", spec: { name: "", description: "", method: "GET", url: "https://", params: [] } },
};

export async function toolsView() {
	const tools = await api.get("/tools");
	const made = tools.filter((t) => t.source === "http");
	const scripts = tools.filter((t) => t.source === "script");
	const code = tools.filter((t) => t.source !== "http" && t.source !== "script");
	const href = (t) => t.source === "http" ? `#/tool/${enc(t.name)}` : t.source === "script" ? `#/script/${enc(t.name)}` : null;
	const kind = (t) => t.source === "http" ? tr(`HTTP · ${t.spec?.method || ""}`) : t.source === "script" ? "TypeScript" : "Java";
	const card = (t) => h(href(t) ? "a" : "div", { class: "card unit tool-unit" + (t.source === "script" ? " ts" : ""), href: href(t) },
		h("div", { class: "top" }, swatch("tools"), h("div", { style: { minWidth: 0 } },
			h("div", { class: "kind" }, kind(t)), h("h3", {}, t.name))),
		h("p", {}, t.description || ""),
		h("div", { class: "chips" }, t.tools.map((x) => h("span", { class: "chip mono" }, x.name + "()"))),
		h("div", { class: "foot" },
			h("span", { class: "small muted" }, t.usedBy.length ? tr(`used by ${t.usedBy.join(", ")}`) : "no agent uses it yet"),
			h("span", { class: "grow" }),
			href(t) ? h("span", { class: "btn ghost sm" }, "Open") : null));
	return h("div", { class: "page" },
		head("Tools", "Hands for your agents",
			"A tool is something an agent can do: call an API, send a message, look something up, run code. Make one without code, or write it in TypeScript with total freedom (or ask a model to write it). Try it with real data, then snap it onto any agent.",
			h("div", { class: "row" },
				h("a", { class: "btn", href: "#/tool/new" }, icon("globe"), "New HTTP tool"),
				h("a", { class: "btn primary", href: "#/script/new" }, icon("plus"), "New in TypeScript"))),
		h("div", { class: "explain" },
			h("div", {}, h("b", {}, "1"), h("span", {}, "The model reads the tool's description and decides to call it")),
			h("div", {}, h("b", {}, "2"), h("span", {}, "Forja runs the tool with the arguments the model chose: an API call, or your code in a sandbox")),
			h("div", {}, h("b", {}, "3"), h("span", {}, "The answer goes back to the model, which uses it to reply"))),
		h("div", { class: "section-head" }, h("h2", {}, "In TypeScript"), h("span", { class: "count" }, scripts.length)),
		h("p", { class: "muted small", style: { marginTop: "-4px" } }, "Any logic you can write: call several APIs, remember things between calls, use other tools, ask a model. Runs in a sandbox. Agents can write these too (see the toolsmith agent)."),
		h("div", { class: "rack" }, scripts.map(card),
			h("a", { class: "card unit new", href: "#/script/new" }, h("span", { class: "plus" }, icon("plus")), h("h3", {}, "New in TypeScript"), h("p", {}, "Start from a template, or describe it and let a model write it."))),
		h("div", { class: "section-head" }, h("h2", {}, "No code (HTTP)"), h("span", { class: "count" }, made.length)),
		h("div", { class: "rack" }, made.map(card),
			h("a", { class: "card unit new", href: "#/tool/new" }, h("span", { class: "plus" }, icon("plus")), h("h3", {}, "New HTTP tool"), h("p", {}, "Any HTTP API: start from a template that already works."))),
		h("div", { class: "section-head" }, h("h2", {}, "Built in (Java)"), h("span", { class: "count" }, code.length)),
		h("p", { class: "muted small", style: { marginTop: "-4px" } }, "Classes with @Toolset in your app, and the ones Forja brings: clock, web search, code runner, toolsmith."),
		h("div", { class: "rack" }, code.map(card)));
}

export async function toolView(name, params) {
	await refresh();
	const isNew = !name || name === "new";
	let spec;
	if (isNew) {
		const tpl = TOOL_TEMPLATES[params?.get("t") || ""] || null;
		spec = structuredClone((tpl || TOOL_TEMPLATES.weather).spec);
	}
	else spec = (await api.get(`/tools/${enc(name)}`)).spec;
	spec.headers = spec.headers || {};
	spec.params = spec.params || [];
	let original = isNew ? null : spec.name;
	let dirty = isNew;

	const status = h("span", { class: "badge" }, isNew ? "new" : "saved");
	const mark = () => { dirty = true; status.textContent = tr("unsaved"); status.className = "badge warn"; schedule(); };

	// ---------- the form ----------
	const form = h("div", { class: "tool-form" });
	const yamlPre = h("pre", { class: "yaml" }, "…");
	let timer;
	function schedule() { clearTimeout(timer); timer = setTimeout(previewYaml, 300); }
	async function previewYaml() {
		try { const r = await api.post("/tools/preview", spec); yamlPre.textContent = r.yaml; callName.textContent = r.toolName + "()"; }
		catch (e) { yamlPre.textContent = e.message; }
	}
	const callName = h("code", {}, "…");

	const inp = (value, set, attrs = {}) => h("input", { class: "input", value: value ?? "", oninput: (e) => { set(e.target.value); mark(); }, ...attrs });
	const area = (value, set, attrs = {}) => h("textarea", { class: "input", rows: 5, oninput: (e) => { set(e.target.value); mark(); }, ...attrs }, value ?? "");

	function renderForm() {
		form.replaceChildren(
			h("section", { class: "tf-sec" },
				h("div", { class: "tf-num" }, "1"),
				h("div", { class: "grow" },
					h("h3", {}, "What it is"),
					h("p", { class: "muted small" }, "The description is the most important line: the model reads it to decide when to call the tool."),
					h("div", { class: "grid2" },
						field("Name", inp(spec.name, (v) => { spec.name = v.toLowerCase().replace(/[^a-z0-9-]/g, "-"); }, { placeholder: "weather" }), h("span", {}, "The model calls it as ", callName)),
						field("What it does", inp(spec.description, (v) => { spec.description = v; }, { placeholder: "Current weather at a place…" }))))),
			h("section", { class: "tf-sec" },
				h("div", { class: "tf-num" }, "2"),
				h("div", { class: "grow" },
					h("h3", {}, "What the model must give"),
					h("p", { class: "muted small" }, "Each argument becomes a {{placeholder}} you can use in the URL, headers and body."),
					paramsTable())),
			h("section", { class: "tf-sec" },
				h("div", { class: "tf-num" }, "3"),
				h("div", { class: "grow" },
					h("h3", {}, "The call"),
					h("div", { class: "req-line" },
						h("select", { class: "input method", onchange: (e) => { spec.method = e.target.value; mark(); renderForm(); } },
							["GET", "POST", "PUT", "PATCH", "DELETE"].map((m) => h("option", { value: m, selected: m === spec.method ? "selected" : null }, m))),
						inp(spec.url, (v) => { spec.url = v; }, { class: "input mono", placeholder: "https://api.example.com/items?q={{query}}" })),
					placeholders(),
					headersTable(),
					["POST", "PUT", "PATCH"].includes(spec.method) ? field("Body", area(spec.body, (v) => { spec.body = v; }, { class: "input mono", placeholder: '{"text": "{{message}}"}' }),
						"Empty sends the arguments as JSON. In a JSON body, {{x}} is escaped for you: write \"{{x}}\" between quotes.") : null)),
			h("section", { class: "tf-sec" },
				h("div", { class: "tf-num" }, "4"),
				h("div", { class: "grow" },
					h("h3", {}, "What goes back to the model"),
					h("p", { class: "muted small" }, "Small models get lost in big answers: keep only the part that matters."),
					h("div", { class: "grid3" },
						field("Keep only (JSON path)", inp(spec.pick, (v) => { spec.pick = v; }, { class: "input mono", placeholder: "current  ·  items.0.title" })),
						field("At most (characters)", inp(spec.maxChars ?? 4000, (v) => { spec.maxChars = parseInt(v) || null; }, { type: "number", min: "200", step: "500" })),
						field("Wait at most (seconds)", inp(spec.timeoutSeconds ?? 20, (v) => { spec.timeoutSeconds = parseInt(v) || null; }, { type: "number", min: "1", max: "120" }))))));
	}

	function field(label, control, hint) {
		return h("label", { class: "field" }, h("span", {}, label), control, hint ? h("small", { class: "muted" }, hint) : null);
	}

	function placeholders() {
		const names = spec.params.map((p) => p.name).filter(Boolean);
		return h("div", { class: "phs" }, h("span", { class: "muted small" }, "Insert:"),
			names.length ? names.map((n) => h("button", { class: "chip mono", title: "Add to the URL", onclick: () => { spec.url += `{{${n}}}`; mark(); renderForm(); } }, `{{${n}}}`)) : h("span", { class: "muted small" }, "add an argument first"),
			h("button", { class: "chip mono key", title: "A key kept in Models > Keys", onclick: () => { const k = prompt(tr("Name of the key (as saved in Models > Keys):"), "MY_API_KEY"); if (k) { spec.headers.Authorization = `Bearer {{secret:${k}}}`; mark(); renderForm(); } } }, icon("key"), "{{secret:…}}"));
	}

	function paramsTable() {
		const rows = spec.params.map((p, i) => h("div", { class: "prow" },
			h("input", { class: "input mono", value: p.name || "", placeholder: "city", oninput: (e) => { p.name = e.target.value.replace(/[^A-Za-z0-9_]/g, "_"); mark(); } }),
			h("select", { class: "input", onchange: (e) => { p.type = e.target.value; mark(); } }, ["string", "number", "integer", "boolean"].map((t) => h("option", { value: t, selected: t === p.type ? "selected" : null }, t))),
			h("input", { class: "input", value: p.description || "", placeholder: tr("What it is, for the model"), oninput: (e) => { p.description = e.target.value; mark(); } }),
			h("input", { class: "input mono", value: p.example || "", placeholder: tr("example"), oninput: (e) => { p.example = e.target.value; mark(); renderTry(); } }),
			h("label", { class: "toggle", title: "Required" }, h("input", { type: "checkbox", checked: p.required !== false ? "checked" : null, onchange: (e) => { p.required = e.target.checked; mark(); } }), h("span", { class: "small" }, "Required")),
			h("button", { class: "btn ghost sm", title: "Remove", onclick: () => { spec.params.splice(i, 1); mark(); renderForm(); renderTry(); } }, icon("x"))));
		return h("div", { class: "ptable" },
			spec.params.length ? h("div", { class: "prow head" }, ["Name", "Type", "Description", "Example", "", ""].map((c) => h("span", {}, c))) : null,
			rows,
			h("button", { class: "btn sm", onclick: () => { spec.params.push({ name: "", type: "string", description: "", required: true, example: "" }); mark(); renderForm(); renderTry(); } }, icon("plus"), "Add an argument"));
	}

	function headersTable() {
		const entries = Object.entries(spec.headers);
		const set = (list) => { spec.headers = Object.fromEntries(list.filter(([k]) => k)); mark(); };
		return h("details", { class: "hdrs", open: entries.length ? "open" : null },
			h("summary", {}, tr(`Headers · ${entries.length}`)),
			entries.map(([k, v], i) => h("div", { class: "hrow" },
				h("input", { class: "input mono", value: k, oninput: (e) => { entries[i][0] = e.target.value; set(entries); } }),
				h("input", { class: "input mono", value: v, oninput: (e) => { entries[i][1] = e.target.value; set(entries); } }),
				h("button", { class: "btn ghost sm", onclick: () => { entries.splice(i, 1); set(entries); renderForm(); } }, icon("x")))),
			h("button", { class: "btn sm", onclick: () => { spec.headers[""] = ""; entries.push(["", ""]); renderForm(); } }, icon("plus"), "Add a header"));
	}

	// ---------- trying it ----------
	const tryBox = h("div", { class: "try" });
	const args = {};
	function renderTry() {
		spec.params.forEach((p) => { if (args[p.name] === undefined) args[p.name] = p.example || ""; });
		tryBox.replaceChildren(
			h("div", { class: "try-head" }, h("b", {}, "Try it"), h("span", { class: "muted small" }, "with real data, before any agent uses it")),
			h("div", { class: "try-args" }, spec.params.filter((p) => p.name).map((p) => h("label", { class: "field" }, h("span", { class: "mono" }, p.name),
				h("input", { class: "input mono", value: args[p.name] ?? "", oninput: (e) => { args[p.name] = e.target.value; } })))),
			h("button", { class: "btn hot", onclick: run }, icon("play"), "Call the API"),
			result);
	}
	const result = h("div", { class: "try-out" }, h("p", { class: "muted small" }, "The request Forja sends and what the model reads back show up here."));
	async function run() {
		result.replaceChildren(h("p", { class: "muted small" }, "Calling…"));
		const typed = {};
		for (const p of spec.params) {
			const v = args[p.name];
			if (v === "" || v === undefined) continue;
			typed[p.name] = p.type === "number" || p.type === "integer" ? Number(v) : p.type === "boolean" ? v === "true" : v;
		}
		try {
			const r = await api.post("/tools/try", { spec, args: typed });
			const ok = r.status >= 200 && r.status < 400;
			result.replaceChildren(
				h("div", { class: "req" }, h("span", { class: "verb" }, r.method), h("span", { class: "mono" }, r.url)),
				h("div", { class: "row", style: { gap: "8px", margin: "8px 0" } },
					h("span", { class: "badge " + (ok ? "ok" : "bad") }, r.status ? `HTTP ${r.status}` : "failed"),
					h("span", { class: "badge" }, fmtMs(r.ms)),
					h("span", { class: "badge" }, tr(`${(r.result || "").length} characters to the model`))),
				h("div", { class: "eyebrow", style: { margin: "10px 0 6px" } }, "What the model reads"),
				h("pre", { class: "yaml sees" }, r.result || ""),
				r.response && r.response !== r.result ? h("details", {}, h("summary", { class: "small muted" }, "Whole answer of the API"), h("pre", { class: "yaml" }, r.response)) : null);
		}
		catch (e) { result.replaceChildren(h("p", { class: "lesson" }, e.message)); }
	}

	// ---------- saving ----------
	async function save() {
		try {
			const r = await api.put(`/tools/${enc(original || spec.name)}`, spec);
			toast(tr(`${r.spec.name} saved`));
			dirty = false;
			status.textContent = tr("saved"); status.className = "badge ok";
			if (original !== r.spec.name) { original = r.spec.name; history.replaceState(null, "", `#/tool/${enc(original)}`); }
			await refresh();
			renderUse();
		}
		catch (e) { toast(e.message, true); }
	}
	async function del() {
		if (!original || !confirm(tr(`Delete the tool ${original}? Agents that use it lose it.`))) return;
		await api.del(`/tools/${enc(original)}`);
		toast(tr(`${original} deleted`));
		location.hash = "#/tools";
	}

	const useBox = h("div", { class: "use" });
	function renderUse() {
		const o = store.overview;
		const users = o.agents.filter((a) => (a.tools || []).includes(original));
		useBox.replaceChildren(
			h("div", { class: "eyebrow" }, "Agents with this tool"),
			users.length ? h("div", { class: "chips" }, users.map((a) => h("a", { class: "chip", href: `#/agent/${enc(a.name)}` }, a.name))) : h("p", { class: "muted small" }, original ? "None yet." : "Save the tool first."),
			original ? h("div", { class: "row", style: { marginTop: "10px" } },
				h("select", { class: "input", style: { width: "auto", flex: 1 }, id: "addto" }, o.agents.filter((a) => !(a.tools || []).includes(original)).map((a) => h("option", { value: a.name }, a.name))),
				h("button", { class: "btn", onclick: async () => {
					const who = document.getElementById("addto").value;
					if (!who) return;
					const a = (await api.get(`/agents/${enc(who)}`)).spec;
					a.tools = [...new Set([...(a.tools || []), original])];
					await api.put(`/agents/${enc(who)}`, a);
					toast(tr(`${original} added to ${who}`));
					await refresh(); renderUse();
				} }, icon("plus"), "Give it to")) : null);
	}

	const templates = h("div", { class: "tpl-row" }, Object.entries(TOOL_TEMPLATES).map(([k, t]) => h("button", { class: "tpl", onclick: () => {
		if (dirty && !isNew && !confirm(tr("Replace what you wrote with the template?"))) return;
		const keep = original;
		spec = structuredClone(t.spec); spec.headers = spec.headers || {}; spec.params = spec.params || [];
		original = keep; Object.keys(args).forEach((a) => delete args[a]);
		mark(); renderForm(); renderTry();
	} }, h("b", {}, t.label), h("small", {}, t.hint))));

	const el = h("div", { class: "page tool-page" },
		h("div", { class: "page-head" },
			h("a", { class: "btn ghost", href: "#/tools" }, "←"),
			h("div", { class: "grow" }, h("div", { class: "eyebrow" }, "Tool · HTTP"), h("h1", {}, isNew ? "New tool" : spec.name)),
			status,
			original ? h("button", { class: "btn danger ghost", onclick: del, title: "Delete" }, icon("trash")) : null,
			h("button", { class: "btn primary", onclick: save }, icon("save"), "Save")),
		isNew ? h("div", {}, h("div", { class: "eyebrow", style: { marginBottom: "8px" } }, "Start from"), templates) : null,
		h("div", { class: "tool-grid" },
			h("div", { class: "card pad" }, form),
			h("div", { class: "tool-side" },
				h("div", { class: "card pad" }, tryBox),
				h("div", { class: "card pad" }, useBox),
				h("details", { class: "card pad" }, h("summary", { class: "eyebrow" }, tr(`YAML · tools/${spec.name || "…"}.yaml`)), yamlPre))));
	renderForm(); renderTry(); renderUse(); previewYaml();
	return { el };
}

// ================================================================ models and keys

/** Services people use, with their address filled in. Every one but Anthropic speaks the OpenAI API. */
const PRESETS = [
	{ id: "openai", label: "OpenAI", kind: "openai", baseUrl: "", models: ["gpt-5-mini", "gpt-5"], note: "platform.openai.com/api-keys" },
	{ id: "anthropic", label: "Anthropic", kind: "anthropic", baseUrl: "", models: ["claude-sonnet-5-5", "claude-haiku-5-5"], note: "console.anthropic.com" },
	{ id: "gemini", label: "Google Gemini", kind: "openai", baseUrl: "https://generativelanguage.googleapis.com/v1beta/openai", models: [], note: "aistudio.google.com/apikey" },
	{ id: "groq", label: "Groq", kind: "openai", baseUrl: "https://api.groq.com/openai/v1", models: [], note: "console.groq.com/keys · very fast" },
	{ id: "openrouter", label: "OpenRouter", kind: "openai", baseUrl: "https://openrouter.ai/api/v1", models: [], note: "one key, hundreds of models" },
	{ id: "deepseek", label: "DeepSeek", kind: "openai", baseUrl: "https://api.deepseek.com/v1", models: ["deepseek-chat"], note: "platform.deepseek.com" },
	{ id: "mistral", label: "Mistral", kind: "openai", baseUrl: "https://api.mistral.ai/v1", models: [], note: "console.mistral.ai" },
	{ id: "custom", label: "Other (OpenAI-compatible)", kind: "openai", baseUrl: "http://localhost:1234/v1", models: [], note: "vLLM, LM Studio, Together, Azure…" },
];

export async function modelsView(tab) {
	await refresh();
	const o = store.overview;
	tab = tab || "local";
	const el = h("div", { class: "page" });
	const body = h("div");
	const tabs = h("div", { class: "seg" }, [["local", "On this machine"], ["hosted", "Hosted, paid per token"], ["keys", "Keys"]].map(([k, label]) =>
		h("a", { class: k === tab ? "on" : "", href: `#/models/${k}` }, label)));
	el.append(head("Models", "Brains for your agents",
		"Open-weight models run free on your own hardware through Ollama. Hosted models (OpenAI, Anthropic, Gemini, Groq…) answer faster and reason better, and cost per token. Mix them: a hosted brain for the hard agent, a local one for the rest."),
	tabs, body);
	if (tab === "local") body.append(localModels(o));
	else if (tab === "hosted") body.append(await hostedModels());
	else body.append(await keysPanel());
	return el;
}

function localModels(o) {
	const usedBy = (m) => o.agents.filter((a) => Object.values(a.models || {}).includes(m)).map((a) => a.name);
	const local = o.models.filter((m) => !m.provider);
	return h("div", {},
		h("p", { class: "lesson" }, "On a server without a GPU, size decides speed: 3B answers in a blink but trips on tools, 7–8B is the sweet spot for an agent, 14B reasons better at a third of the speed."),
		!o.ollama.reachable ? h("div", { class: "empty" }, tr(`Ollama is not answering at ${o.ollama.url}.`))
			: h("div", { class: "card" }, h("table", { class: "tbl" },
				h("thead", {}, h("tr", {}, ["Model", "Size", "Params", "Quant", "Can", "In memory", "Used by"].map((c) => h("th", {}, c)))),
				h("tbody", {}, local.map((m) => h("tr", {},
					h("td", {}, h("div", { class: "row", style: { gap: "8px" } }, swatch(m.capabilities.includes("vision") ? "vision" : m.capabilities.includes("embedding") ? "knowledge" : "model", 22), h("b", { class: "mono" }, m.name))),
					h("td", { class: "num" }, fmtBytes(m.size)), h("td", { class: "num" }, m.parameters || "–"), h("td", { class: "mono small" }, m.quantization || ""),
					h("td", {}, h("div", { class: "chips" }, m.capabilities.filter((c) => c !== "completion").map((c) => h("span", { class: "badge " + c }, c)))),
					h("td", {}, m.loaded ? h("span", { class: "badge loaded" }, "loaded") : ""),
					h("td", { class: "small" }, usedBy(m.name).join(", "))))))),
		h("p", { class: "small muted", style: { marginTop: "12px" } }, "Install more with ", h("span", { class: "mono" }, "ollama pull <model>"), ". Models that can use tools are the ones that can be an agent's brain."));
}

async function hostedModels() {
	const providers = await api.get("/providers");
	const wrap = h("div", {});
	const list = h("div", { class: "prov-list" });
	const editor = h("div");
	function render() {
		list.replaceChildren(...providers.map((p) => h("div", { class: "card prov" },
			h("div", { class: "row" }, h("span", { class: "prov-logo" }, p.name.slice(0, 2)), h("div", { class: "grow" }, h("b", {}, p.name), h("div", { class: "small muted mono" }, p.effectiveBaseUrl)),
				h("span", { class: "badge " + (p.hasKey ? "ok" : "bad") }, p.hasKey ? tr(`key ${p.maskedKey}`) : "no key")),
			h("div", { class: "chips" }, p.models.length ? p.models.map((m) => h("span", { class: "chip mono" }, `${p.name}/${m}`)) : h("span", { class: "muted small" }, "No models chosen yet")),
			h("div", { class: "row small muted" }, p.priceIn != null || p.priceOut != null ? tr(`US$ ${p.priceIn ?? 0} in · US$ ${p.priceOut ?? 0} out, per million tokens`) : "No prices: runs will not show their cost",
				h("span", { class: "grow" }), h("button", { class: "btn sm", onclick: () => edit(p) }, "Edit")))),
		h("div", { class: "card prov add" }, h("b", {}, "Connect a provider"), h("p", { class: "muted small" }, "Pick a service: its address is filled in for you."),
			h("div", { class: "preset-grid" }, PRESETS.map((pr) => h("button", { class: "preset", onclick: () => edit(null, pr) }, h("b", {}, pr.label), h("small", {}, pr.note))))));
	}
	function edit(p, preset) {
		const isNew = !p;
		const draft = p ? { ...p, apiKey: "" } : { name: preset.id === "custom" ? "local-llm" : preset.id, kind: preset.kind, baseUrl: preset.baseUrl, models: [...preset.models], priceIn: null, priceOut: null, apiKey: "" };
		const found = h("div", { class: "found" });
		const models = h("textarea", { class: "input mono", rows: 3, placeholder: "gpt-5-mini, gpt-5", oninput: (e) => { draft.models = e.target.value.split(/[\s,]+/).filter(Boolean); } }, draft.models.join(", "));
		const box = h("div", { class: "card pad prov-edit" },
			h("div", { class: "row" }, h("h3", { class: "grow" }, isNew ? tr(`Connect ${preset.label}`) : tr(`Edit ${p.name}`)), h("button", { class: "btn ghost sm", onclick: () => editor.replaceChildren() }, icon("x"))),
			h("div", { class: "grid2" },
				lab("Name", h("input", { class: "input mono", value: draft.name, oninput: (e) => { draft.name = e.target.value.toLowerCase().replace(/[^a-z0-9-]/g, "-"); } }), "Agents name its models as name/model."),
				lab("Speaks", h("select", { class: "input", onchange: (e) => { draft.kind = e.target.value; } },
					[["openai", "the OpenAI API"], ["anthropic", "the Anthropic API"]].map(([k, l]) => h("option", { value: k, selected: k === draft.kind ? "selected" : null }, l))))),
			lab("Address of the API", h("input", { class: "input mono", value: draft.baseUrl || "", placeholder: draft.kind === "anthropic" ? "https://api.anthropic.com" : "https://api.openai.com/v1", oninput: (e) => { draft.baseUrl = e.target.value; } }), "Leave empty for the official one."),
			lab("API key", h("input", { class: "input mono", type: "password", autocomplete: "off", placeholder: p?.hasKey ? tr(`kept: ${p.maskedKey} (type to replace)`) : "sk-…", oninput: (e) => { draft.apiKey = e.target.value; } }),
				tr(`Kept in Forja's database as ${p?.keyRef || (draft.name || "name").toUpperCase().replace(/-/g, "_") + "_API_KEY"}, never in an agent's YAML. An environment variable with that name works too.`)),
			h("div", { class: "row" }, h("button", { class: "btn", onclick: async () => {
				try {
					await saveDraft(false);
					found.replaceChildren(h("p", { class: "muted small" }, "Asking which models the key can use…"));
					const r = await api.post(`/providers/${enc(draft.name)}/discover`);
					found.replaceChildren(h("p", { class: "small" }, tr(`The key works: ${r.models.length} models. Click to add.`)),
						h("div", { class: "chips pick" }, r.models.slice(0, 120).map((m) => h("button", { class: "chip mono" + (draft.models.includes(m) ? " on" : ""), onclick: (e) => {
							draft.models = draft.models.includes(m) ? draft.models.filter((x) => x !== m) : [...draft.models, m];
							e.currentTarget.classList.toggle("on"); models.value = draft.models.join(", ");
						} }, m))));
				}
				catch (e) { found.replaceChildren(h("p", { class: "lesson" }, e.message)); }
			} }, icon("approve"), "Check the key and list its models"), h("span", { class: "muted small" }, "Free: listing models spends no tokens.")),
			found,
			lab("Models offered to agents", models),
			h("div", { class: "grid2" },
				lab("US$ per million tokens in", h("input", { class: "input", type: "number", step: "0.01", value: draft.priceIn ?? "", oninput: (e) => { draft.priceIn = e.target.value === "" ? null : parseFloat(e.target.value); } })),
				lab("US$ per million tokens out", h("input", { class: "input", type: "number", step: "0.01", value: draft.priceOut ?? "", oninput: (e) => { draft.priceOut = e.target.value === "" ? null : parseFloat(e.target.value); } }))),
			h("p", { class: "muted small" }, "With prices, every run shows what it cost. Check them on the provider's page: they change."),
			h("div", { class: "row" },
				!isNew ? h("button", { class: "btn danger ghost", onclick: async () => { if (!confirm(tr(`Remove ${p.name}? Agents using its models stop working.`))) return; await api.del(`/providers/${enc(p.name)}`); await reload(); } }, icon("trash"), "Remove") : null,
				h("span", { class: "grow" }),
				h("button", { class: "btn primary", onclick: async () => { try { await saveDraft(true); } catch (e) { toast(e.message, true); } } }, icon("save"), "Save")));
		async function saveDraft(close) {
			const saved = await api.put(`/providers/${enc(p?.name || draft.name)}`, draft);
			draft.apiKey = "";
			if (p && p.name !== saved.name) p.name = saved.name;
			p = saved;
			if (close) { toast(tr(`${saved.name} saved`)); await reload(); }
		}
		editor.replaceChildren(box);
		box.scrollIntoView({ behavior: "smooth", block: "start" });
	}
	function lab(label, control, hint) { return h("label", { class: "field" }, h("span", {}, label), control, hint ? h("small", { class: "muted" }, hint) : null); }
	async function reload() { providers.splice(0, providers.length, ...(await api.get("/providers"))); editor.replaceChildren(); await refresh(); render(); }
	render();
	wrap.append(editor, list,
		h("p", { class: "lesson", style: { marginTop: "18px" } }, "Hosted models cost money per token: a long agent loop with tools can make many calls. Set prices to see the cost of each run, and try a cheap model first."));
	return wrap;
}

async function keysPanel() {
	const keys = await api.get("/secrets");
	const name = h("input", { class: "input mono", placeholder: "MY_API_KEY" });
	const value = h("input", { class: "input mono", type: "password", placeholder: tr("the value"), autocomplete: "off" });
	return h("div", {},
		h("p", { class: "lesson" }, "Keys and tokens live here, not in the YAML of agents and tools, so you can share those freely. A tool uses one as {{secret:NAME}}. If a key is not here, Forja looks for an environment variable with the same name."),
		h("div", { class: "card" }, keys.length ? h("table", { class: "tbl" },
			h("thead", {}, h("tr", {}, ["Name", "Value", "Changed", ""].map((c) => h("th", {}, c)))),
			h("tbody", {}, keys.map((k) => h("tr", {},
				h("td", { class: "mono" }, h("b", {}, k.name)), h("td", { class: "mono muted" }, k.masked),
				h("td", { class: "small muted" }, new Date(k.updatedAt).toLocaleString()),
				h("td", { class: "num" }, h("button", { class: "btn ghost sm danger", onclick: async () => { if (!confirm(tr(`Delete ${k.name}?`))) return; await api.del(`/secrets/${enc(k.name)}`); location.reload(); } }, icon("trash")))))))
			: h("div", { class: "empty" }, "No keys yet.")),
		h("div", { class: "card pad", style: { marginTop: "14px" } },
			h("b", {}, "Add a key"),
			h("div", { class: "row", style: { marginTop: "10px" } }, name, value,
				h("button", { class: "btn primary", onclick: async () => {
					try { await api.put(`/secrets/${enc(name.value.trim())}`, { value: value.value }); toast(tr(`${name.value} saved`)); location.reload(); }
					catch (e) { toast(e.message, true); }
				} }, icon("save"), "Save"))));
}

// ================================================================ connect

export async function connectView() {
	await refresh();
	const o = store.overview;
	const origin = location.origin;
	const FORMATS = {
		openai: { label: "OpenAI format", base: `${origin}/forja/v1`, hint: "OpenAI SDKs, Open WebUI, n8n, LibreChat, Continue, Flowise, Gemini and Groq clients…" },
		anthropic: { label: "Anthropic format", base: `${origin}/forja/anthropic`, hint: "Anthropic SDKs and apps made for Claude (Messages API)" },
		tools: { label: "Tools over HTTP", base: `${origin}/forja/api/tools/call`, hint: "call any tool directly, without an agent" },
	};
	let format = "openai";
	let model = o.agents[0]?.name || "assistant";
	const snippets = h("div", { class: "snips" });
	const endpoint = h("div", { class: "endpoint card" });
	const out = h("pre", { class: "yaml sees" }, tr("The answer shows up here."));
	const ask = h("input", { class: "input", value: tr("Hi! In one sentence, what can you do?") });
	const tabs = h("div", { class: "seg" });
	const pickRow = h("div", { class: "row", style: { marginBottom: "12px" } });

	function blocks() {
		const f = FORMATS[format];
		if (format === "openai") return [
			["curl", `curl ${f.base}/chat/completions \\\n  -H "Content-Type: application/json" \\\n  -H "Authorization: Bearer forja" \\\n  -d '{\n    "model": "${model}",\n    "messages": [{"role": "user", "content": "Hi!"}]\n  }'`],
			["Python", `from openai import OpenAI\n\nclient = OpenAI(base_url="${f.base}", api_key="forja")\n\nanswer = client.chat.completions.create(\n    model="${model}",\n    messages=[{"role": "user", "content": "Hi!"}],\n    user="customer-42",  # the agent keeps this person's conversation\n)\nprint(answer.choices[0].message.content)`],
			["JavaScript", `import OpenAI from "openai";\n\nconst client = new OpenAI({ baseURL: "${f.base}", apiKey: "forja" });\n\nconst stream = await client.chat.completions.create({\n  model: "${model}",\n  messages: [{ role: "user", content: "Hi!" }],\n  stream: true,\n});\nfor await (const chunk of stream) process.stdout.write(chunk.choices[0]?.delta?.content ?? "");`],
			["Apps", `Open WebUI, n8n, LibreChat, Continue, Flowise…\n\nAdd an "OpenAI" (or "OpenAI-compatible") connection with:\n  Base URL: ${f.base}\n  API key:  forja  (or your password / forja.api-key)\nEvery agent shows up as a model; flows as flow:<name>.`],
		];
		if (format === "anthropic") return [
			["curl", `curl ${f.base}/v1/messages \\\n  -H "Content-Type: application/json" \\\n  -H "x-api-key: forja" \\\n  -H "anthropic-version: 2023-06-01" \\\n  -d '{\n    "model": "${model}",\n    "max_tokens": 1024,\n    "messages": [{"role": "user", "content": "Hi!"}]\n  }'`],
			["Python", `import anthropic\n\nclient = anthropic.Anthropic(base_url="${f.base}", api_key="forja")\n\nmessage = client.messages.create(\n    model="${model}",\n    max_tokens=1024,\n    metadata={"user_id": "customer-42"},  # the agent keeps this person's conversation\n    messages=[{"role": "user", "content": "Hi!"}],\n)\nprint(message.content[0].text)`],
			["TypeScript", `import Anthropic from "@anthropic-ai/sdk";\n\nconst client = new Anthropic({ baseURL: "${f.base}", apiKey: "forja" });\n\nconst stream = client.messages.stream({\n  model: "${model}",\n  max_tokens: 1024,\n  messages: [{ role: "user", content: "Hi!" }],\n});\nstream.on("text", (text) => process.stdout.write(text));\nawait stream.finalMessage();`],
			["Apps", `Apps and SDKs made for Claude:\n  Base URL: ${f.base}\n  API key:  forja  (or your password / forja.api-key)\nThe agent's name is the model; flows are flow:<name>.\nsystem is passed to the agent as extra instructions.`],
		];
		const fn = "convertCurrency";
		return [
			["curl", `curl ${f.base}/${fn} \\\n  -H "Content-Type: application/json" \\\n  -d '{"amount": 100, "from": "USD"}'`],
			["Python", `import requests\n\nr = requests.post("${f.base}/${fn}", json={"amount": 100, "from": "USD"})\nprint(r.json()["result"])`],
			["n8n", `HTTP Request node\n  Method: POST\n  URL:    ${f.base}/<toolName>\n  Body:   JSON with the tool's arguments\nThe answer is {"result": "...", "ms": 123}.`],
		];
	}

	function render() {
		const f = FORMATS[format];
		tabs.replaceChildren(...Object.entries(FORMATS).map(([k, v]) => h("a", { href: "#", class: k === format ? "on" : "", onclick: (e) => { e.preventDefault(); format = k; render(); } }, tr(v.label))));
		const routes = format === "openai"
			? [h("span", {}, h("code", {}, "GET /models"), tr(" lists agents and flows")), h("span", {}, h("code", {}, "POST /chat/completions"), tr(" with stream on or off")), h("span", {}, h("code", {}, "user"), tr(" or "), h("code", {}, "X-Forja-Session"), tr(" keeps a conversation"))]
			: format === "anthropic"
				? [h("span", {}, h("code", {}, "GET /v1/models"), tr(" lists agents and flows")), h("span", {}, h("code", {}, "POST /v1/messages"), tr(" with stream on or off")), h("span", {}, h("code", {}, "metadata.user_id"), tr(" keeps a conversation"))]
				: [h("span", {}, h("code", {}, "POST /<toolName>"), tr(" body: the tool's arguments as JSON"))];
		endpoint.replaceChildren(
			h("div", { class: "eyebrow" }, tr("Base URL")),
			h("div", { class: "row" }, h("code", { class: "big" }, f.base), h("button", { class: "btn sm", onclick: () => copy(f.base, "URL") }, icon("clip"), tr("Copy"))),
			h("p", { class: "small muted", style: { margin: 0 } }, tr(f.hint)),
			h("div", { class: "row small muted" }, ...routes));
		pickRow.replaceChildren(...(format === "tools" ? [h("span", { class: "muted small" }, tr("Every tool function of this Forja, Java, HTTP or TypeScript, by its name."))]
			: [h("span", { class: "muted" }, tr("Model:")), select]));
		snippets.replaceChildren(...blocks().map(([label, code]) => h("div", { class: "snip" },
			h("div", { class: "snip-head" }, h("b", {}, label), h("button", { class: "btn ghost sm", onclick: () => copy(code, label) }, icon("clip"), tr("Copy"))),
			h("pre", {}, code))));
	}

	/** Reads a server-sent stream and hands each JSON data line to onData. */
	async function readStream(res, onData) {
		const reader = res.body.getReader(); const dec = new TextDecoder(); let buf = "";
		for (;;) {
			const { value, done } = await reader.read();
			if (done) break;
			buf += dec.decode(value, { stream: true });
			let cut;
			while ((cut = buf.indexOf("\n\n")) >= 0) {
				const line = buf.slice(0, cut).split("\n").find((l) => l.startsWith("data:"))?.slice(5).trim();
				buf = buf.slice(cut + 2);
				if (line && line !== "[DONE]") onData(JSON.parse(line));
			}
		}
	}

	async function tryIt() {
		out.textContent = tr("Asking… (a local model may take a while the first time)");
		const t0 = performance.now();
		try {
			if (format === "tools") {
				const r = await api.post("/tools/call/convertCurrency", { amount: 100, from: "USD" });
				out.textContent = r.result;
				out.append(h("span", { class: "muted" }, tr(`\n\n— ${fmtMs(performance.now() - t0)}, convertCurrency over HTTP`)));
				return;
			}
			const anthropic = format === "anthropic";
			const res = anthropic
				? await fetch(`${FORMATS.anthropic.base}/v1/messages`, { method: "POST", headers: { "Content-Type": "application/json" },
					body: JSON.stringify({ model, max_tokens: 1024, stream: true, messages: [{ role: "user", content: ask.value }] }) })
				: await fetch(`${FORMATS.openai.base}/chat/completions`, { method: "POST", headers: { "Content-Type": "application/json" },
					body: JSON.stringify({ model, messages: [{ role: "user", content: ask.value }], stream: true }) });
			if (!res.ok) { out.textContent = (await res.json()).error?.message || res.statusText; return; }
			out.textContent = "";
			await readStream(res, (j) => {
				out.textContent += anthropic
					? (j.type === "content_block_delta" ? j.delta?.text || "" : j.type === "error" ? j.error?.message || "" : "")
					: j.choices?.[0]?.delta?.content || j.error?.message || "";
			});
			out.append(h("span", { class: "muted" }, tr(anthropic ? `\n\n— ${fmtMs(performance.now() - t0)}, through the Anthropic API` : `\n\n— ${fmtMs(performance.now() - t0)}, through the OpenAI API`)));
		}
		catch (e) { out.textContent = e.message; }
	}

	const select = h("select", { class: "input", style: { width: "auto" }, onchange: (e) => { model = e.target.value; render(); } },
		h("optgroup", { label: tr("Agents") }, o.agents.map((a) => h("option", { value: a.name }, a.name))),
		o.flows.length ? h("optgroup", { label: tr("Flows") }, o.flows.map((f) => h("option", { value: "flow:" + f.name }, "flow:" + f.name))) : null);
	render();
	return h("div", { class: "page" },
		head("Connect", "Plug your agents into anything",
			"Forja speaks the API of the big paid providers. Any app, SDK or automation made for OpenAI or for Anthropic (Claude) talks to your agents: change the address and use the agent's name as the model. Tools, memory and teams keep working behind it."),
		tabs,
		endpoint,
		h("div", { class: "connect-grid" },
			h("div", {}, pickRow, snippets),
			h("div", { class: "card pad try-live" },
				h("b", {}, "Try the API from here"),
				h("p", { class: "muted small" }, "This box calls the same endpoint any client would."),
				h("div", { class: "row" }, ask, h("button", { class: "btn hot", onclick: tryIt }, icon("send"), "Send")),
				out,
				h("div", { class: "eyebrow", style: { margin: "18px 0 8px" } }, "Other ways out"),
				h("div", { class: "ways" },
					h("a", { class: "way", href: "#/agents" }, swatch("data"), h("div", {}, h("b", {}, "Download an agent as a project"), h("small", {}, "on its page, tab Take it")), icon("save")),
					h("div", { class: "way" }, swatch("agent"), h("div", {}, h("b", {}, "Embed it in Java"), h("small", {}, "add forja-studio and call AgentRunner")), icon("tools")),
					h("div", { class: "way" }, swatch("mcp"), h("div", {}, h("b", {}, "Protect the API"), h("small", {}, "set FORJA_PASSWORD (or forja.api-key): clients send it as their API key")), icon("key"))))));
}
