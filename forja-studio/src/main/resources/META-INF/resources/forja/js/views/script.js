// Tools written in TypeScript: an editor that checks as you type, tries with real data,
// and can ask a model to write or fix the code.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, fmtMs, toast, debounce } from "../ui.js";
import { refresh, store } from "../app.js";

const enc = encodeURIComponent;
/** replaceChildren without the "null" text a missing child would leave. */
const put = (el, ...kids) => el.replaceChildren(...kids.filter((k) => k !== null && k !== undefined && k !== false));

/** Starting points: each one runs as it is, so trying it shows the shape. */
const TEMPLATES = {
	api: { label: "Call an API", hint: "fetch + JSON", code: `toolset({ description: "Countries: facts about any country" });

tool({
  name: "countryFacts",
  description: "Capital, population, languages and currency of a country. Use it for any question about a country.",
  params: {
    country: "string: the country name in English, e.g. Brazil",
  },
  async run({ country }) {
    const r = await fetch(\`https://restcountries.com/v3.1/name/\${encodeURIComponent(country)}?fields=name,capital,population,languages,currencies\`);
    if (!r.ok) throw new Error(\`No country named "\${country}": write its name in English\`);
    const [c] = await r.json();
    return {
      name: c.name.common,
      capital: c.capital?.[0],
      population: c.population,
      languages: Object.values(c.languages ?? {}),
      currencies: Object.keys(c.currencies ?? {}),
    };
  },
});
` },
	logic: { label: "Pure logic", hint: "no API: business days", code: `toolset({ description: "Calendar math the model gets wrong" });

const HOLIDAYS = ["01-01", "04-21", "05-01", "09-07", "10-12", "11-02", "11-15", "11-20", "12-25"]; // Brazil, fixed dates

function isBusinessDay(d: Date): boolean {
  const day = d.getUTCDay();
  const md = d.toISOString().slice(5, 10);
  return day !== 0 && day !== 6 && !HOLIDAYS.includes(md);
}

tool({
  name: "addBusinessDays",
  description: "The date that is N business days after a date (skips weekends and Brazilian national holidays). Use it for deadlines.",
  params: {
    start: "string: the start date, YYYY-MM-DD",
    days: "integer: how many business days to add, e.g. 10",
  },
  run({ start, days }) {
    const d = new Date(start + "T12:00:00Z");
    if (isNaN(d.getTime())) throw new Error("start must be a date like 2026-03-15");
    let left = days;
    while (left > 0) {
      d.setUTCDate(d.getUTCDate() + 1);
      if (isBusinessDay(d)) left--;
    }
    return { date: d.toISOString().slice(0, 10), weekday: d.toLocaleDateString("en", { weekday: "long", timeZone: "UTC" }) };
  },
});
` },
	memory: { label: "With memory", hint: "store: a shopping list", code: `toolset({ description: "Shopping list that the agent keeps for you" });

type Item = { name: string; qty: number; added: string };

tool({
  name: "addToList",
  description: "Adds an item to the shopping list. Use it when the user wants to remember to buy something.",
  params: {
    name: "string: what to buy, e.g. coffee",
    qty: "integer?: how many, 1 when left out",
  },
  run({ name, qty = 1 }) {
    const list = store.get<Item[]>("list", []);
    const found = list.find((i) => i.name.toLowerCase() === name.toLowerCase());
    if (found) found.qty += qty;
    else list.push({ name, qty, added: new Date().toISOString().slice(0, 10) });
    store.set("list", list);
    return \`\${list.length} items on the list\`;
  },
});

tool({
  name: "showList",
  description: "The whole shopping list.",
  run() {
    const list = store.get<Item[]>("list", []);
    return list.length ? list.map((i) => \`\${i.qty}x \${i.name}\`).join("\\n") : "The list is empty";
  },
});

tool({
  name: "clearList",
  description: "Empties the shopping list, after the user bought everything.",
  approval: true,
  run() {
    store.delete("list");
    return "List cleared";
  },
});
` },
	ai: { label: "With AI inside", hint: "ask: classify a message", code: `toolset({ description: "Sorts customer messages" });

tool({
  name: "classifyMessage",
  description: "Classifies a customer message by topic and urgency. Use it before answering or routing a message.",
  params: {
    message: "string: the customer's message, as written",
  },
  run({ message }) {
    const answer = ask(
      \`Classify this customer message. Answer only JSON like {"topic": "billing|delivery|bug|other", "urgent": true, "why": "..."}.\\n\\nMessage: \${message}\`,
      { system: "You are a precise classifier. Output JSON only." },
    );
    const json = answer.slice(answer.indexOf("{"), answer.lastIndexOf("}") + 1);
    try { return JSON.parse(json); }
    catch { throw new Error("The model did not answer JSON: " + answer.slice(0, 200)); }
  },
});
` },
	compose: { label: "Combine tools", hint: "tools.call: search + summary", code: `toolset({ description: "News briefings" });

tool({
  name: "briefing",
  description: "A five-line briefing about a topic, from a fresh web search, with sources. Use it for 'what is new about X'.",
  params: {
    topic: "string: what to look up, e.g. electric cars in Brazil",
  },
  run({ topic }) {
    const results = tools.call("webSearch", { query: topic });
    log("search returned", String(results).length, "characters");
    return ask(\`From these search results, write 5 short lines about "\${topic}", each ending with its source link.\\n\\n\${results}\`);
  },
});
` },
	key: { label: "With a key", hint: "secret: GitHub", code: `toolset({ description: "GitHub: repositories and issues" });

tool({
  name: "openIssues",
  description: "The latest open issues of a GitHub repository, with title and link.",
  params: {
    repo: "string: owner/name, e.g. spring-projects/spring-ai",
    limit: "integer?: how many, 5 when left out",
  },
  run({ repo, limit = 5 }) {
    const headers: Record<string, string> = { Accept: "application/vnd.github+json" };
    try { headers.Authorization = \`Bearer \${secret("GITHUB_TOKEN")}\`; } catch { /* public repos work without */ }
    const r = http.get(\`https://api.github.com/repos/\${repo}/issues\`, { headers, query: { state: "open", per_page: limit } });
    if (!r.ok) throw new Error(\`GitHub answered \${r.status} for \${repo}\`);
    return r.json<any[]>().map((i) => ({ title: i.title, url: i.html_url, comments: i.comments }));
  },
});
` },
};

export async function scriptView(name) {
	await refresh();
	const isNew = !name || name === "new";
	let original = isNew ? null : name;
	let code = isNew ? TEMPLATES.api.code : (await api.get(`/scripts/${enc(name)}`)).code;
	let declared = [];
	let dirty = isNew;
	const args = {};

	const status = h("span", { class: "badge" }, isNew ? "new" : "saved");
	const mark = () => { dirty = true; status.textContent = tr("unsaved"); status.className = "badge warn"; };
	const nameInput = h("input", { class: "input mono", placeholder: tr("file name, e.g. countries"), value: original || "", style: { maxWidth: "260px" },
		oninput: (e) => { e.target.value = e.target.value.toLowerCase().replace(/[^a-z0-9-]/g, "-"); } });

	// ---------- the editor ----------
	const gutter = h("div", { class: "gutter" });
	const area = h("textarea", { class: "code-area", spellcheck: "false", autocapitalize: "off", wrap: "off" }, code);
	const check = h("div", { class: "check" });
	let badLine = null;
	function lines() {
		const n = area.value.split("\n").length;
		put(gutter, ...Array.from({ length: n }, (_, i) => h("span", { class: i + 1 === badLine ? "bad" : "" }, String(i + 1))));
		gutter.scrollTop = area.scrollTop;
	}
	area.addEventListener("scroll", () => { gutter.scrollTop = area.scrollTop; });
	area.addEventListener("keydown", (e) => {
		if (e.key === "Tab") {
			e.preventDefault();
			const s = area.selectionStart;
			area.setRangeText("  ", s, area.selectionEnd, "end");
			area.dispatchEvent(new Event("input"));
		}
		if ((e.ctrlKey || e.metaKey) && e.key === "s") { e.preventDefault(); save(); }
		if ((e.ctrlKey || e.metaKey) && e.key === "Enter") { e.preventDefault(); runIt(); }
	});
	const recheck = debounce(async () => {
		try {
			const r = await api.post("/scripts/check", { name: nameInput.value || "draft", code: area.value });
			declared = r.tools; badLine = null;
			check.className = "check ok";
			put(check, icon("approve"), h("span", {}, tr(`Loads · ${r.tools.length} tools: `)), ...r.tools.map((t) => h("code", {}, t.name + "()")));
			renderTry();
		}
		catch (e) {
			badLine = e.body?.line || null;
			check.className = "check bad";
			put(check, icon("x"), h("span", {}, e.message));
		}
		lines();
	}, 450);
	area.addEventListener("input", () => { code = area.value; mark(); lines(); recheck(); });

	// ---------- try it ----------
	const tryBox = h("div");
	const out = h("div", { class: "try-out" });
	let fnName = null;
	function renderTry() {
		if (!declared.length) { put(tryBox, h("p", { class: "muted small" }, "When the code loads, its tools show up here.")); return; }
		if (!declared.some((t) => t.name === fnName)) fnName = declared[0].name;
		const fn = declared.find((t) => t.name === fnName);
		put(tryBox, 
			h("div", { class: "try-head" }, h("b", {}, "Try it"), h("span", { class: "muted small" }, "real data, nothing saved")),
			declared.length > 1 ? h("div", { class: "seg fns" }, declared.map((t) => h("a", { href: "#", class: t.name === fnName ? "on" : "", onclick: (e) => { e.preventDefault(); fnName = t.name; renderTry(); } }, t.name))) : null,
			h("p", { class: "small muted", style: { margin: "0 0 10px" } }, fn.description),
			h("div", { class: "try-args" }, fn.params.map((p) => {
				const key = fn.name + "." + p.name;
				const input = p.enum ? h("select", { class: "input", onchange: (e) => { args[key] = e.target.value; } }, ["", ...p.enum].map((v) => h("option", { value: v, selected: args[key] === v ? "selected" : null }, v)))
					: p.type === "boolean" ? h("select", { class: "input", onchange: (e) => { args[key] = e.target.value; } }, ["", "true", "false"].map((v) => h("option", { value: v, selected: args[key] === v ? "selected" : null }, v)))
					: h("input", { class: "input" + (p.type === "string" ? "" : " mono"), value: args[key] ?? "", placeholder: p.type === "array" ? '["a", "b"]' : p.type === "object" ? '{"a": 1}' : "", oninput: (e) => { args[key] = e.target.value; } });
				return h("div", { class: "field" }, h("label", {}, h("span", { class: "mono" }, p.name), " ", h("small", { class: "muted" }, p.type + (p.required ? "" : tr(" · optional")))), input, p.description ? h("small", { class: "muted" }, p.description) : null);
			})),
			h("button", { class: "btn hot", onclick: runIt, title: "Ctrl+Enter" }, icon("play"), "Run"),
			out);
	}
	function value(p, raw) {
		if (raw === undefined || raw === "") return undefined;
		if (p.type === "number" || p.type === "integer") return Number(raw);
		if (p.type === "boolean") return raw === "true";
		if (p.type === "array" || p.type === "object") { try { return JSON.parse(raw); } catch { throw new Error(tr(`${p.name}: write it as JSON`)); } }
		return raw;
	}
	async function runIt() {
		const fn = declared.find((t) => t.name === fnName);
		if (!fn) return;
		const a = {};
		try { for (const p of fn.params) { const v = value(p, args[fn.name + "." + p.name]); if (v !== undefined) a[p.name] = v; } }
		catch (e) { toast(e.message, true); return; }
		put(out, h("p", { class: "muted small thinking" }, "Running…"));
		try {
			const r = await api.post("/scripts/try", { name: nameInput.value || "draft", code: area.value, function: fn.name, args: a });
			let pretty = r.result;
			try { pretty = JSON.stringify(JSON.parse(r.result), null, 2); } catch { /* text */ }
			if (r.line) { badLine = r.line; lines(); }
			put(out, 
				h("div", { class: "row small" }, h("span", { class: "badge " + (r.error ? "bad" : "ok") }, r.error ? tr("failed") : tr("worked")), h("span", { class: "badge" }, fmtMs(r.ms)),
					r.error ? null : h("span", { class: "badge" }, tr(`${(r.result || "").length} characters to the model`))),
				r.error ? h("p", { class: "lesson" }, r.line ? tr(`Line ${r.line}: ${r.error}`) : r.error) : h("pre", { class: "yaml sees" }, pretty || tr("(nothing returned)")),
				r.logs?.length ? h("details", { open: "open" }, h("summary", { class: "small muted" }, tr(`Log · ${r.logs.length}`)), h("pre", { class: "yaml logs" }, r.logs.join("\n"))) : null);
		}
		catch (e) { put(out, h("p", { class: "lesson" }, e.message)); }
	}

	// ---------- a model writes it ----------
	const models = (store.overview.models || []).filter((m) => !m.name.includes("embed") && (m.capabilities || []).includes("completion"));
	const pick = h("select", { class: "input", style: { width: "auto" } }, models.map((m) => h("option", { value: m.name }, m.name + (m.provider ? tr(" · paid") : ""))));
	const want = h("textarea", { class: "input", rows: 3, placeholder: tr("e.g. Look up a Brazilian company by CNPJ and return its name, status and address") });
	const drafting = h("div", { class: "small muted" });
	async function draft(fix) {
		const description = want.value.trim() || (fix ? "Fix this tool" : "");
		if (!description) { want.focus(); return; }
		put(drafting, h("span", { class: "thinking" }, tr(`${pick.value} is writing… (a local model may take a minute)`)));
		try {
			const r = await api.post("/scripts/draft", { description, model: pick.value, name: nameInput.value, code: fix ? area.value : "", error: fix ? check.textContent : "" });
			area.value = r.code; code = r.code; mark(); lines(); recheck();
			put(drafting, tr(`Written in ${fmtMs(r.ms)}${r.error ? ": it does not load yet, press Fix" : ". Try it, then save."}`));
		}
		catch (e) { put(drafting, h("span", { class: "bad" }, e.message)); }
	}
	const aiBox = h("div", {},
		h("div", { class: "try-head" }, h("b", {}, "Write it with AI"), h("span", { class: "muted small" }, "say what it does: the model writes the file, you try it")),
		want,
		h("div", { class: "row", style: { marginTop: "8px" } }, pick, h("button", { need: "editor", class: "btn", onclick: () => draft(false) }, icon("spark"), "Write"), h("button", { class: "btn ghost", onclick: () => draft(true) }, "Fix")),
		drafting);

	// ---------- give it to an agent ----------
	const useBox = h("div", { class: "use" });
	function renderUse() {
		const o = store.overview;
		const users = o.agents.filter((a) => (a.tools || []).includes(original));
		put(useBox, 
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

	// ---------- what the code can use ----------
	const typesPre = h("pre", { class: "yaml types" }, "…");
	api.get("/scripts/types").then((r) => { typesPre.textContent = r.types; }).catch(() => null);
	const cheat = h("div", { class: "cheat" }, [
		["http.get(url, { query, headers })", "call an API: .json(), .text(), .status"],
		["await fetch(url, init)", "the same, the familiar way"],
		["secret(\"NAME\")", "a key from Models & keys"],
		["store.get(k) / store.set(k, v)", "memory kept between calls"],
		["tools.call(\"webSearch\", {...})", "any other tool"],
		["ask(\"prompt\", { model })", "a model inside your tool"],
		["log(...)", "shows up here when you run it"],
	].map(([c, d]) => h("div", {}, h("code", {}, c), h("span", {}, d))));

	async function save() {
		const n = nameInput.value.trim();
		if (!n) { nameInput.focus(); toast(tr("Give the file a name"), true); return; }
		try {
			const r = await api.put(`/scripts/${enc(n)}`, { code: area.value });
			if (original && original !== n) await api.del(`/scripts/${enc(original)}`).catch(() => null);
			toast(tr(`${r.name} saved`));
			dirty = false; status.textContent = tr("saved"); status.className = "badge ok";
			if (original !== n) { original = n; history.replaceState(null, "", `#/script/${enc(n)}`); }
			await refresh(); renderUse();
		}
		catch (e) { toast(e.message, true); if (e.body?.line) { badLine = e.body.line; lines(); } }
	}
	async function del() {
		if (!original || !confirm(tr(`Delete the tool ${original}? Agents that use it lose it.`))) return;
		await api.del(`/scripts/${enc(original)}`);
		toast(tr(`${original} deleted`));
		location.hash = "#/tools";
	}

	const templates = h("div", { class: "tpl-row" }, Object.entries(TEMPLATES).map(([, t]) => h("button", { class: "tpl", onclick: () => {
		if (dirty && !isNew && !confirm(tr("Replace what you wrote with the template?"))) return;
		area.value = t.code; code = t.code; mark(); lines(); recheck();
	} }, h("b", {}, t.label), h("small", {}, t.hint))));

	const el = h("div", { class: "page tool-page" },
		h("div", { class: "page-head" },
			h("a", { class: "btn ghost", href: "#/tools" }, "←"),
			h("div", { class: "grow" }, h("div", { class: "eyebrow" }, "Tool · TypeScript"), h("div", { class: "row" }, h("h1", { style: { margin: 0 } }, isNew ? "New tool" : original), nameInput)),
			status,
			original ? h("button", { need: "editor", class: "btn danger ghost", onclick: del, title: "Delete" }, icon("trash")) : null,
			h("button", { need: "editor", class: "btn primary", onclick: save, title: "Ctrl+S" }, icon("save"), "Save")),
		h("div", {}, h("div", { class: "eyebrow", style: { marginBottom: "8px" } }, "Start from"), templates),
		h("div", { class: "tool-grid" },
			h("div", { class: "card editor-card" },
				h("div", { class: "editor-top" }, h("span", { class: "mono small" }, tr(`tools/${original || nameInput.value || "…"}.ts`)), h("span", { class: "grow" }), h("span", { class: "small muted" }, "Tab · Ctrl+S save · Ctrl+Enter run")),
				h("div", { class: "editor" }, gutter, area),
				check),
			h("div", { class: "tool-side" },
				h("div", { class: "card pad" }, tryBox),
				h("div", { class: "card pad" }, aiBox),
				h("div", { class: "card pad" }, h("div", { class: "eyebrow", style: { marginBottom: "8px" } }, "What your code can use"), cheat,
					h("details", {}, h("summary", { class: "small muted" }, "All the types (forja.d.ts)"), typesPre)),
				h("div", { class: "card pad" }, useBox))));
	lines(); renderTry(); renderUse(); recheck();
	return { el };
}
