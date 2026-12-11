// Triggers: run an agent or a flow on a schedule, or when another system calls a webhook.
import { t as tr } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, swatch, toast, fmtMs } from "../ui.js";
import { store, refresh } from "../app.js";

const enc = encodeURIComponent;

/** Schedules people actually want, in Spring's six-field cron (second minute hour day month weekday). */
const PRESETS = [
	["0 0 8 * * MON-FRI", "Weekdays at 8:00"],
	["0 0 * * * *", "Every hour"],
	["0 */15 * * * *", "Every 15 minutes"],
	["0 0 18 * * *", "Every day at 18:00"],
	["0 0 9 * * MON", "Mondays at 9:00"],
];

function when(ms) {
	if (!ms) return "–";
	return new Date(ms).toLocaleString(undefined, { dateStyle: "short", timeStyle: "short" });
}

function hookUrl(t) {
	return `${location.origin}/forja/hooks/${t.name}?token=${t.token}`;
}

export async function triggersView(name) {
	await refresh();
	const o = store.overview;
	const el = h("div", { class: "page" });
	const list = h("div");
	const editor = h("div");
	el.append(h("div", { class: "page-head" },
		h("div", { class: "grow" }, h("div", { class: "eyebrow" }, "Triggers"), h("h1", {}, "Run on its own"),
			h("p", { class: "lede" }, "An agent or a flow that starts by itself: on a schedule (every weekday at 8, every hour…) or when another system calls its webhook, with the request body as the message. The runs show up in Metrics like any other.")),
		h("button", { need: "editor", class: "btn hot", onclick: () => edit(null) }, icon("plus"), "New trigger")),
	editor, list);

	async function load() {
		const triggers = await api.get("/triggers");
		if (!triggers.length) {
			list.replaceChildren(h("div", { class: "empty" }, "No triggers yet. Create one: a daily summary, a report every Monday, or a webhook your ERP calls when an order comes in."));
			return triggers;
		}
		list.replaceChildren(h("div", { class: "rack" }, triggers.map((t) => h("div", { class: "card unit trig" + (t.enabled ? "" : " off") },
			h("div", { class: "top" }, swatch(t.flow ? "flow" : "agent"),
				h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, t.webhook ? tr("webhook") : t.schedule), h("h3", {}, t.name)),
				h("span", { class: "badge" + (t.enabled ? " ok" : "") }, t.enabled ? "on" : "off")),
			h("p", {}, t.description || tr(`Runs ${t.flow || t.agent}`)),
			h("div", { class: "small muted" }, tr(`→ ${t.flow ? "flow" : "agent"} ${t.flow || t.agent}`),
				t.next ? tr(` · next ${when(t.next)}`) : "", t.last ? tr(` · last ${when(t.last.at)}`) : ""),
			t.webhook ? h("div", { class: "hook" }, h("code", { class: "small" }, `POST /forja/hooks/${t.name}?token=…`),
				h("button", { class: "btn ghost sm", title: "Copy the full address, with its token", onclick: async () => { await navigator.clipboard.writeText(hookUrl(t)).catch(() => null); toast("Copied"); } }, icon("clip"))) : null,
			(t.runs || []).length ? h("div", { class: "trig-runs" }, t.runs.map((r) => h("span", { class: "badge" + (r.status === "completed" ? "" : " loaded"), title: `${when(r.startedAt)} · ${fmtMs(r.durationMs)}\n${(r.output || r.error || "").slice(0, 300)}` }, r.status === "completed" ? "✓" : "✗"))) : null,
			h("div", { class: "foot" },
				h("button", { class: "btn ghost", onclick: () => edit(t) }, "Edit"),
				h("span", { class: "grow" }),
				h("button", { need: "editor", class: "btn", onclick: () => runNow(t) }, icon("play"), "Run now"))))));
		return triggers;
	}

	async function runNow(t) {
		let body = "";
		if (t.webhook) {
			const v = prompt(tr("Body to send (as if the webhook was called):"), '{"example": true}');
			if (v === null) return;
			body = v;
		}
		try {
			const res = await fetch(`api/triggers/${enc(t.name)}/run`, { method: "POST", headers: { "Content-Type": "text/plain", "X-Forja-Studio": "1" }, body });
			const data = await res.json();
			if (!res.ok) throw new Error(data.error || res.statusText);
			toast(tr("Started: follow it in Metrics"));
			setTimeout(load, 1500);
		}
		catch (e) { toast(e.message, true); }
	}

	function edit(t) {
		const isNew = !t;
		const d = t ? { ...t } : { name: "", description: "", agent: o.agents[0]?.name || "", flow: "", schedule: PRESETS[0][0], text: "", enabled: true, token: null };
		let kind = d.webhook || (t && !t.schedule) ? "webhook" : "schedule";
		const lab = (label, control, hint) => h("label", { class: "field" }, h("span", {}, label), control, hint ? h("small", { class: "muted" }, hint) : null);
		const inp = (k, attrs = {}) => h("input", { class: "input", value: d[k] ?? "", ...attrs, oninput: (e) => { d[k] = e.target.value; } });
		const sched = h("div");
		function renderSched() {
			sched.replaceChildren(kind === "schedule"
				? lab("When", h("div", {}, inp("schedule", { class: "input mono", id: "trig-cron" }),
					h("div", { class: "chips", style: { marginTop: "6px" } }, PRESETS.map(([c, l]) => h("button", { class: "chip", onclick: (e) => { e.preventDefault(); d.schedule = c; document.getElementById("trig-cron").value = c; } }, l)))),
					"Cron with seconds: second minute hour day month weekday. In the server's time zone.")
				: h("p", { class: "small muted" }, t?.token ? h("span", {}, tr("Address: "), h("code", {}, `${location.origin}/forja/hooks/${d.name}?token=…`), tr(" (the token is in the card's copy button). Send the token in ?token= or in the X-Forja-Token header.")) : "Save it to get the address and its secret token. Whoever has the token can start it."));
		}
		const targets = [...o.agents.map((a) => ["agent:" + a.name, tr(`agent · ${a.name}`)]), ...(o.flows || []).map((f) => ["flow:" + f.name, tr(`flow · ${f.name}`)])];
		const box = h("div", { class: "card pad", style: { marginBottom: "18px" } },
			h("div", { class: "row" }, h("h3", { class: "grow" }, isNew ? "New trigger" : tr(`Edit ${t.name}`)), h("button", { class: "btn ghost sm", onclick: () => editor.replaceChildren() }, icon("x"))),
			h("div", { class: "grid2" },
				lab("Name", inp("name", { class: "input mono", disabled: isNew ? null : "disabled", placeholder: "daily-summary" })),
				lab("Starts", h("select", { class: "input", onchange: (e) => { const [k, n] = e.target.value.split(":"); d.agent = k === "agent" ? n : ""; d.flow = k === "flow" ? n : ""; } },
					targets.map(([v, l]) => h("option", { value: v, selected: v === (d.flow ? "flow:" + d.flow : "agent:" + d.agent) ? "selected" : null }, l))))),
			lab("What it is for", inp("description", { placeholder: "e.g. sums up yesterday's orders" })),
			h("div", { class: "seg", style: { margin: "6px 0 10px" } }, [["schedule", "On a schedule"], ["webhook", "When called (webhook)"]].map(([k, l]) =>
				h("a", { class: k === kind ? "on" : "", href: "javascript:void 0", onclick: (e) => { kind = k; e.target.parentNode.querySelectorAll("a").forEach((a) => a.classList.toggle("on", a === e.target)); renderSched(); } }, l))),
			sched,
			lab("Message", h("textarea", { class: "input", rows: 3, placeholder: "e.g. Summarize the orders of {{date}}.", oninput: (e) => { d.text = e.target.value; } }, d.text || ""),
				"What the agent receives. {{body}} is the webhook's body, {{date}} today's date, {{now}} date and time. Empty = the body as it came."),
			h("label", { class: "toggle field" }, h("input", { type: "checkbox", checked: d.enabled ? "checked" : null, onchange: (e) => { d.enabled = e.target.checked; } }), "On"),
			h("div", { class: "row", style: { gap: "8px", marginTop: "10px" } },
				h("button", { need: "editor", class: "btn primary", onclick: save }, icon("save"), "Save"),
				isNew ? null : h("button", { need: "editor", class: "btn danger ghost", onclick: del }, icon("trash"), "Delete")));
		renderSched();
		editor.replaceChildren(box);
		box.scrollIntoView({ behavior: "smooth", block: "start" });

		async function save() {
			const body = { name: d.name, description: d.description, agent: d.agent || null, flow: d.flow || null,
				schedule: kind === "schedule" ? d.schedule : null, text: d.text, enabled: d.enabled, token: d.token || null };
			try {
				await api.put(`/triggers/${enc(d.name || "x")}`, body);
				toast("Saved");
				editor.replaceChildren();
				load();
			}
			catch (e) { toast(e.message, true); }
		}
		async function del() {
			if (!confirm(tr(`Delete the trigger ${t.name}?`))) return;
			await api.del(`/triggers/${enc(t.name)}`);
			editor.replaceChildren();
			load();
		}
	}

	const triggers = await load().catch((e) => { list.replaceChildren(h("div", { class: "empty" }, e.message)); return []; });
	if (name) { const t = triggers.find((x) => x.name === name); if (t) edit(t); }
	return { el };
}
