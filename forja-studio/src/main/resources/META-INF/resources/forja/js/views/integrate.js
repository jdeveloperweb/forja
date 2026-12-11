// Integrations: everything another system needs to use your agents, in the order you need it.
// Address, key and agent first (with the real values of this Forja), then how to call, how
// conversations work, what to expect, and a checklist before going live.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, fmtMs } from "../ui.js";
import { store, refresh } from "../app.js";

const copy = async (text, what) => {
	try { await navigator.clipboard.writeText(text); toast(tr(`${what} copied`)); }
	catch { toast(tr("Select and copy"), true); }
};

export async function integrateView() {
	await refresh();
	const telemetry = await api.get("/telemetry").catch(() => null);
	const o = store.overview;
	const access = o.access || {};
	const origin = (access.publicUrl || location.origin).replace(/\/+$/, "");
	const local = /^https?:\/\/(localhost|127\.0\.0\.1|\[::1\])(:|\/|$)/.test(origin);
	const KEY = access.apiKey ? "YOUR_CLIENT_KEY" : access.password ? "YOUR_PASSWORD" : "forja";
	const targets = [...o.agents.map((a) => ({ id: a.name, kind: "agent", spec: a })), ...o.flows.map((f) => ({ id: "flow:" + f.name, kind: "flow", spec: f }))];
	let target = targets[0]?.id || "assistant";
	let way = "simple";

	const WAYS = {
		simple: { label: "Simple HTTP", base: `${origin}/forja/api/agents`, for: "Any language, n8n, Zapier, Make, a spreadsheet script: one POST, the whole answer back." },
		openai: { label: "OpenAI format", base: `${origin}/forja/v1`, for: "Apps and SDKs made for OpenAI: Open WebUI, n8n's OpenAI node, LibreChat, Flowise, the openai package. Streams." },
		anthropic: { label: "Anthropic format", base: `${origin}/forja/anthropic`, for: "Apps and SDKs made for Claude (Messages API): the anthropic package. Streams." },
		tools: { label: "One tool, no agent", base: `${origin}/forja/api/tools/call`, for: "Run a single tool (a TypeScript, HTTP or Java function) when you do not need an agent to decide anything." },
	};

	// ---------------------------------------------------------------- 1, 2, 3
	const agentInfo = h("div", { class: "small muted" });
	const pick = h("select", { class: "input", onchange: (e) => { target = e.target.value; render(); } },
		h("optgroup", { label: tr("Agents") }, o.agents.map((a) => h("option", { value: a.name }, a.name))),
		o.flows.length ? h("optgroup", { label: tr("Flows") }, o.flows.map((f) => h("option", { value: "flow:" + f.name }, "flow:" + f.name))) : null);

	const keyText = access.apiKey
		? [h("b", {}, "A client key is set (FORJA_API_KEY)."), " ", tr("Systems send it as their key. It opens only the agent APIs, never the Studio.")]
		: access.password
			? [h("b", {}, "Systems use the Studio password as key."), " ", tr("Better: give them a key of their own, FORJA_API_KEY in the .env, so you can change one without the other.")]
			: [h("b", { class: "bad-text" }, "No key: anyone who reaches this address can use your agents."), " ", tr("Fine on your computer. On a server, Forja creates a password (./forja.sh up).")];

	const steps = h("div", { class: "integ-steps" },
		h("div", { class: "card pad integ-step" },
			h("span", { class: "integ-n" }, "1"), h("b", {}, "The address"),
			h("div", { class: "integ-copy" }, h("code", { class: "big" }, origin), h("button", { class: "btn ghost sm", title: tr("Copy"), onclick: () => copy(origin, tr("Address")) }, icon("clip"))),
			local ? h("p", { class: "small warn-text" }, "This address only works on this computer. For other systems, run Forja on a server with a domain: ./forja.sh up --domain agents.yoursite.com")
				: h("p", { class: "small muted" }, "Every API below starts with it.")),
		h("div", { class: "card pad integ-step" },
			h("span", { class: "integ-n" }, "2"), h("b", {}, "The key"),
			h("p", { class: "small" }, ...keyText),
			h("p", { class: "small muted" }, "Keep the key on your server. A web page or a phone app must not carry it: they call your backend, and your backend calls Forja.")),
		h("div", { class: "card pad integ-step" },
			h("span", { class: "integ-n" }, "3"), h("b", {}, "The agent"),
			pick, agentInfo));

	// ---------------------------------------------------------------- how to call
	const tabs = h("div", { class: "seg integ-tabs" });
	const endpoint = h("div", { class: "endpoint card" });
	const snippets = h("div", { class: "snips" });
	const ask = h("input", { class: "input", value: tr("Hi! In one sentence, what can you do?") });
	const out = h("pre", { class: "yaml sees" }, tr("The answer shows up here."));

	function blocks() {
		const w = WAYS[way];
		const isFlow = target.startsWith("flow:");
		if (way === "simple") {
			if (isFlow) return [["Note", tr("Flows are called through the OpenAI or Anthropic format: pick one of those tabs.")]];
			const url = `${w.base}/${target}/ask`;
			return [
				["curl", `curl ${url} \\\n  -H "Content-Type: application/json" \\\n  -H "Authorization: Bearer ${KEY}" \\\n  -d '{"text": "Hi!", "session": "customer-42"}'`],
				["Python", `import requests\n\nr = requests.post(\n    "${url}",\n    headers={"Authorization": "Bearer ${KEY}"},\n    json={"text": "Hi!", "session": "customer-42"},\n    timeout=300,  # local models can take a few minutes\n)\nprint(r.json()["answer"])`],
				["JavaScript", `const r = await fetch("${url}", {\n  method: "POST",\n  headers: { "Content-Type": "application/json", Authorization: "Bearer ${KEY}" },\n  body: JSON.stringify({ text: "Hi!", session: "customer-42" }),\n});\nconst { answer } = await r.json();`],
				["n8n / Zapier / Make", `HTTP Request\n  Method:  POST\n  URL:     ${url}\n  Header:  Authorization = Bearer ${KEY}\n  Body:    JSON {"text": "{{ the message }}", "session": "{{ the person's id }}"}\n  Timeout: 300 s\n\nThe answer: {"answer": "...", "status": "completed", "runId": "...", "ms": 5230}`],
			];
		}
		if (way === "openai") return [
			["curl", `curl ${w.base}/chat/completions \\\n  -H "Content-Type: application/json" \\\n  -H "Authorization: Bearer ${KEY}" \\\n  -d '{\n    "model": "${target}",\n    "user": "customer-42",\n    "messages": [{"role": "user", "content": "Hi!"}]\n  }'`],
			["Python", `from openai import OpenAI\n\nclient = OpenAI(base_url="${w.base}", api_key="${KEY}", timeout=300)\n\nanswer = client.chat.completions.create(\n    model="${target}",\n    user="customer-42",  # keeps this person's conversation\n    messages=[{"role": "user", "content": "Hi!"}],\n)\nprint(answer.choices[0].message.content)`],
			["JavaScript", `import OpenAI from "openai";\n\nconst client = new OpenAI({ baseURL: "${w.base}", apiKey: "${KEY}" });\n\nconst stream = await client.chat.completions.create({\n  model: "${target}",\n  user: "customer-42",\n  messages: [{ role: "user", content: "Hi!" }],\n  stream: true,\n});\nfor await (const chunk of stream) process.stdout.write(chunk.choices[0]?.delta?.content ?? "");`],
			["Apps", `Add an "OpenAI" (or "OpenAI-compatible") connection:\n  Base URL: ${w.base}\n  API key:  ${KEY}\nEvery agent shows up as a model; flows as flow:<name>.`],
		];
		if (way === "anthropic") return [
			["curl", `curl ${w.base}/v1/messages \\\n  -H "Content-Type: application/json" \\\n  -H "x-api-key: ${KEY}" \\\n  -H "anthropic-version: 2023-06-01" \\\n  -d '{\n    "model": "${target}",\n    "max_tokens": 1024,\n    "metadata": {"user_id": "customer-42"},\n    "messages": [{"role": "user", "content": "Hi!"}]\n  }'`],
			["Python", `import anthropic\n\nclient = anthropic.Anthropic(base_url="${w.base}", api_key="${KEY}", timeout=300)\n\nmessage = client.messages.create(\n    model="${target}",\n    max_tokens=1024,\n    metadata={"user_id": "customer-42"},  # keeps this person's conversation\n    messages=[{"role": "user", "content": "Hi!"}],\n)\nprint(message.content[0].text)`],
			["TypeScript", `import Anthropic from "@anthropic-ai/sdk";\n\nconst client = new Anthropic({ baseURL: "${w.base}", apiKey: "${KEY}" });\n\nconst stream = client.messages.stream({\n  model: "${target}",\n  max_tokens: 1024,\n  metadata: { user_id: "customer-42" },\n  messages: [{ role: "user", content: "Hi!" }],\n});\nstream.on("text", (text) => process.stdout.write(text));\nawait stream.finalMessage();`],
		];
		const fn = "convertCurrency";
		return [
			["curl", `curl ${w.base}/${fn} \\\n  -H "Content-Type: application/json" \\\n  -H "Authorization: Bearer ${KEY}" \\\n  -d '{"amount": 100, "from": "USD"}'`],
			["Python", `import requests\n\nr = requests.post("${w.base}/${fn}",\n    headers={"Authorization": "Bearer ${KEY}"},\n    json={"amount": 100, "from": "USD"})\nprint(r.json()["result"])`],
			["n8n", `HTTP Request\n  Method: POST\n  URL:    ${w.base}/<toolName>\n  Header: Authorization = Bearer ${KEY}\n  Body:   JSON with the tool's arguments\nThe answer: {"result": "...", "ms": 123}`],
		];
	}

	function render() {
		const t = targets.find((x) => x.id === target);
		const isFlow = target.startsWith("flow:");
		// a flow has no /ask of its own: it is called in the OpenAI or Anthropic format
		if (isFlow && way === "simple") way = "openai";
		agentInfo.replaceChildren(...[
			t?.spec.description ? h("p", {}, t.spec.description) : null,
			h("p", {}, tr("Its name is what you send as the agent (or model): "), h("code", {}, target)),
			t?.kind === "agent" && t.spec.tools?.length ? h("p", {}, tr(`Tools: ${t.spec.tools.join(", ")}`)) : null,
			t?.kind === "agent" && t.spec.confirm?.length ? h("p", { class: "warn-text" }, tr(`Asks for approval before: ${t.spec.confirm.join(", ")} (see “Actions that need a yes” below)`)) : null,
			isFlow ? h("p", {}, tr("A flow is called in the OpenAI or Anthropic format.")) : null].filter(Boolean));
		const w = WAYS[way];
		tabs.replaceChildren(...Object.entries(WAYS).filter(([k]) => !(isFlow && k === "simple")).map(([k, v]) => h("a", { href: "#", class: k === way ? "on" : "", onclick: (e) => { e.preventDefault(); way = k; render(); } }, tr(v.label))));
		const main = way === "simple" ? `${w.base}/${target}/ask` : w.base;
		endpoint.replaceChildren(
			h("div", { class: "eyebrow" }, tr(way === "simple" ? "Endpoint" : "Base URL")),
			h("div", { class: "integ-copy" }, h("code", { class: "big" }, main), h("button", { class: "btn sm", onclick: () => copy(main, "URL") }, icon("clip"), tr("Copy"))),
			h("p", { class: "small muted", style: { margin: 0 } }, tr(w.for)));
		snippets.replaceChildren(...blocks().map(([label, code]) => h("div", { class: "snip" },
			h("div", { class: "snip-head" }, h("b", {}, tr(label)), h("button", { class: "btn ghost sm", onclick: () => copy(code, label) }, icon("clip"), tr("Copy"))),
			h("pre", {}, code))));
	}

	async function tryIt() {
		out.textContent = tr("Asking… (a local model may take a while the first time)");
		const t0 = performance.now();
		try {
			if (way === "tools") {
				const r = await api.post("/tools/call/convertCurrency", { amount: 100, from: "USD" });
				out.textContent = r.result;
			}
			else if (way === "simple" && !target.startsWith("flow:")) {
				const r = await api.post(`/agents/${encodeURIComponent(target)}/ask`, { text: ask.value });
				out.textContent = r.answer || tr(`(no answer: ${r.status})`);
			}
			else {
				const anthropic = way === "anthropic";
				const res = await fetch(anthropic ? `${WAYS.anthropic.base}/v1/messages` : `${WAYS.openai.base}/chat/completions`, {
					method: "POST", headers: { "Content-Type": "application/json" },
					body: JSON.stringify(anthropic ? { model: target, max_tokens: 1024, messages: [{ role: "user", content: ask.value }] }
						: { model: target, messages: [{ role: "user", content: ask.value }] }),
				});
				const j = await res.json();
				out.textContent = !res.ok ? (j.error?.message || res.statusText) : anthropic ? (j.content?.[0]?.text || "") : (j.choices?.[0]?.message?.content || "");
			}
			out.append("\n\n", h("span", { class: "muted" }, tr(`— ${fmtMs(performance.now() - t0)}, the same call another system would make`)));
		}
		catch (e) { out.textContent = e.message; }
	}

	// ---------------------------------------------------------------- reference
	const ref = [
		["POST", "/forja/api/agents/{agent}/ask", "Ask an agent and wait for the whole answer. Body: text, session (optional)."],
		["POST", "/forja/v1/chat/completions", "OpenAI format. model = agent or flow:name; user keeps the conversation; stream on or off."],
		["GET", "/forja/v1/models", "Lists agents and flows as models."],
		["POST", "/forja/anthropic/v1/messages", "Anthropic format. metadata.user_id keeps the conversation; stream on or off."],
		["POST", "/forja/api/tools/call/{tool}", "Runs one tool with its arguments as the JSON body."],
		["GET", "/forja/api/confirmations", "Actions waiting for a yes."],
		["POST", "/forja/api/confirmations/{id}", "Answers one: {\"approved\": true} or false."],
		["POST", "/forja/api/crivo/{agent}/check", "Runs the agent's tests and waits: 200 approved, 422 not (uses the Studio password)."],
		["GET", "/forja/api/bundle.zip", "Every agent, flow, tool and test in one zip (uses the Studio password)."],
	];

	render();
	return h("div", { class: "page integ" },
		h("div", { class: "page-head" },
			h("div", {}, h("div", { class: "eyebrow" }, tr("Integrations")), h("h1", {}, tr("Use your agents from any system")),
				h("p", { class: "lede" }, tr("A site, an app, a WhatsApp bot, a spreadsheet, an n8n flow: anything that makes an HTTP call can hand a message to an agent and get its answer. You need three things, and then one call.")))),

		h("h4", { class: "eyebrow integ-h" }, "What you need"),
		steps,

		h("h4", { class: "eyebrow integ-h" }, "Then make the call"),
		tabs, endpoint,
		h("div", { class: "connect-grid" },
			h("div", {}, snippets),
			h("div", { class: "card pad try-live" },
				h("b", {}, "Try it from here"),
				h("p", { class: "muted small" }, "This box makes the same call another system would."),
				h("div", { class: "row" }, ask, h("button", { class: "btn hot", onclick: tryIt }, icon("send"), "Send")),
				out)),

		h("h4", { class: "eyebrow integ-h" }, "Good to know"),
		h("div", { class: "integ-know" },
			know("memory", "Each person keeps their conversation",
				"Send the same session for the same person: session (simple HTTP), user (OpenAI) or metadata.user_id (Anthropic). Use your own customer id. The agent remembers what was said and what it learned about them. Without it, each call stands alone; in the OpenAI and Anthropic formats you can then send the whole history yourself."),
			know("model", "Answers take time",
				"A local model on a CPU takes from seconds to a few minutes, more when the agent uses tools. Give your HTTP client a timeout of 5 minutes, or stream the answer (OpenAI and Anthropic formats). For fast answers in production, use a GPU or a paid model for that agent."),
			know("approve", "Actions that need a yes",
				"Tools in the agent's confirm list do not run on their own. The agent answers saying what it will do, and the action waits. Your system lists them with GET /forja/api/confirmations and answers with POST /forja/api/confirmations/{id} and {\"approved\": true}. In the Studio they show up in the Playground."),
			know("x", "When something goes wrong",
				"401: wrong or missing key. 400: unknown agent or empty text. status \"failed\" or \"cancelled\": the run broke or timed out; open its runId in Metrics to see each step. Every call, from any system, is recorded there with its time and cost."),
			know("crivo", "Changing an agent changes its answers",
				"A change saved in the Studio is used on the next call. Before saving changes to an agent that is in use, run its tests: ./forja.sh crivo <agent>.")),

		h("h4", { class: "eyebrow integ-h" }, "Before going live"),
		h("div", { class: "card pad" },
			h("ul", { class: "checklist" },
				check(!local, "Forja on a server with a domain and HTTPS", "./forja.sh up --domain agents.yoursite.com"),
				check(access.password, "A password on the Studio", "on a server Forja creates one; ./forja.sh password changes it"),
				check(access.apiKey, "A client key apart from the password", "FORJA_API_KEY=… in the .env, then ./forja.sh restart"),
				check(null, "Your agents, tools and tests are on the server", h("span", {}, tr("Data → Export everything here; Import there (or ./forja.sh export / import)"))),
				check(null, "The keys of paid models and services are set on the server", "Models & keys: keys do not travel in the export"),
				check(null, "The agent passes its tests on the server's model", "./forja.sh crivo <agent>"),
				check(null, "Your system keeps the key on its server and sends a session per person", "")),
			telemetry ? h("p", { class: "small otel-line" }, h("b", {}, "Telemetry: "),
				telemetry.enabled
					? h("span", {}, tr("on"), " → ", h("code", {}, telemetry.endpoint || tr("the app's OpenTelemetry")),
						telemetry.captureContent ? tr(" (with the text of messages)") : tr(" (without the text of messages)"))
					: h("span", { class: "muted" }, tr("off"), " — ", tr("set forja.telemetry.otlp-endpoint (or OTEL_EXPORTER_OTLP_ENDPOINT) to send each run, model call and tool call to Jaeger, Grafana Tempo or Langfuse."))) : null,
			h("div", { class: "row", style: { marginTop: "6px" } },
				h("a", { class: "btn", href: "#/data" }, icon("data"), "Export / import"),
				h("a", { class: "btn", href: "#/crivo" }, icon("crivo"), "Crivo"),
				h("a", { class: "btn", href: "#/models" }, icon("key"), "Models & keys"))),

		h("h4", { class: "eyebrow integ-h" }, "Every address"),
		h("div", { class: "card" }, h("table", { class: "tbl" },
			h("tbody", {}, ref.map(([m, p, d]) => h("tr", {},
				h("td", { class: "mono small" }, m), h("td", {}, h("code", {}, p)), h("td", { class: "small" }, tr(d))))))),
		h("p", { class: "small muted" }, "Other ways out: on an agent's page, Take it anywhere downloads it as a project with its Dockerfile; a Java app can embed Forja (forja-studio) and call AgentRunner."));

	function know(kind, title, text) {
		return h("div", { class: "card pad" }, h("div", { class: "integ-know-head" }, swatch(kind), h("b", {}, title)), h("p", { class: "small" }, text));
	}

	function check(done, title, how) {
		return h("li", { class: done === true ? "done" : done === false ? "todo" : "" },
			h("span", { class: "mark" }, done === true ? "✓" : done === false ? "!" : "○"),
			h("div", {}, h("b", {}, title), how ? h("div", { class: "small muted" }, how) : null));
	}
}
