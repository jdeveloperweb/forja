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
		const bots = triggers.some((t) => t.telegram) ? await api.get("/triggers/telegram/status").catch(() => ({})) : {};
		list.replaceChildren(h("div", { class: "rack" }, triggers.map((t) => h("div", { class: "card unit trig" + (t.enabled ? "" : " off") },
			h("div", { class: "top" }, swatch(t.flow ? "flow" : "agent"),
				h("div", { style: { minWidth: 0 } }, h("div", { class: "kind" }, t.telegram ? "Telegram" + (bots[t.name]?.username ? ` · @${bots[t.name].username}` : "") : t.webhook ? tr("webhook") : t.schedule), h("h3", {}, t.name)),
				h("span", { class: "badge" + (t.enabled ? " ok" : "") }, t.enabled ? "on" : "off")),
			h("p", {}, t.description || tr(`Runs ${t.flow || t.agent}`)),
			h("div", { class: "small muted" }, tr(`→ ${t.flow ? "flow" : "agent"} ${t.flow || t.agent}`),
				t.next ? tr(` · next ${when(t.next)}`) : "", t.last ? tr(` · last ${when(t.last.at)}`) : ""),
			t.telegram ? botLine(bots[t.name]) : null,
			t.webhook ? h("div", { class: "hook" }, h("code", { class: "small" }, `POST /forja/hooks/${t.name}?token=…`),
				h("button", { class: "btn ghost sm", title: "Copy the full address, with its token", onclick: async () => { await navigator.clipboard.writeText(hookUrl(t)).catch(() => null); toast("Copied"); } }, icon("clip"))) : null,
			(t.runs || []).length ? h("div", { class: "trig-runs" }, t.runs.map((r) => h("span", { class: "badge" + (r.status === "completed" ? "" : " loaded"), title: `${when(r.startedAt)} · ${fmtMs(r.durationMs)}\n${(r.output || r.error || "").slice(0, 300)}` }, r.status === "completed" ? "✓" : "✗"))) : null,
			h("div", { class: "foot" },
				h("button", { class: "btn ghost", onclick: () => edit(t) }, "Edit"),
				h("span", { class: "grow" }),
				t.telegram ? null : h("button", { need: "editor", class: "btn", onclick: () => runNow(t) }, icon("play"), "Run now"))))));
		return triggers;
	}

	/** A Telegram bot: connected or not, its last message, and what went wrong. */
	function botLine(s) {
		if (!s) return null;
		const label = { connected: "connected", error: "error", off: "off" }[s.state] || "connecting…";
		return h("div", { class: "tgb-status small" },
			h("span", { class: "badge" + (s.state === "connected" ? " ok" : s.state === "error" ? " loaded" : "") }, tr(label)),
			s.mode === "webhook" ? h("span", { class: "muted" }, tr("webhook")) : null,
			h("span", { class: "muted" }, s.lastMessageAt ? tr(`last message ${when(s.lastMessageAt)} from ${s.lastFrom}`) : tr("no messages yet")),
			s.error ? h("div", { class: "tgb-err" }, s.error) : null);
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
		let kind = t?.telegram ? "telegram" : d.webhook || (t && !t.schedule) ? "webhook" : "schedule";
		const lab = (label, control, hint) => h("label", { class: "field" }, h("span", {}, label), control, hint ? h("small", { class: "muted" }, hint) : null);
		const inp = (k, attrs = {}) => h("input", { class: "input", value: d[k] ?? "", ...attrs, oninput: (e) => { d[k] = e.target.value; } });
		const sched = h("div");
		const msgBox = h("div");
		// the bot token only travels on its way in: the server keeps it in the secrets
		const tg = { token: "", allow: (t?.telegram?.allow || []).join(", "), webhook: !!t?.telegram?.webhook, secret: t?.telegram?.secret || null };
		const tgOut = h("span", { class: "tgb-check" });
		async function checkBot(e) {
			e.preventDefault();
			tgOut.replaceChildren(h("span", { class: "muted" }, "Asking Telegram…"));
			try {
				const res = await fetch("api/triggers/telegram/check", { method: "POST", headers: { "Content-Type": "application/json", "X-Forja-Studio": "1" },
					body: JSON.stringify({ token: tg.token || null, trigger: t?.name || null }) });
				const j = await res.json();
				tgOut.replaceChildren(j.ok ? h("span", { class: "tgb-ok" }, "✓ ", h("b", {}, "@" + j.username), j.name ? ` · ${j.name}` : "")
					: h("span", { class: "bad-text" }, tr(j.error || res.statusText)));
			}
			catch (err) { tgOut.replaceChildren(h("span", { class: "bad-text" }, err.message)); }
		}
		function renderTelegram() {
			return h("div", { class: "tgb-form" },
				lab("Bot token", h("div", { class: "row tgb-row" },
					h("input", { class: "input mono grow", type: "password", autocomplete: "off", placeholder: t?.telegram ? tr("kept in the secrets: paste a new one to replace it") : "123456789:AA…",
						oninput: (e) => { tg.token = e.target.value.trim(); tgOut.replaceChildren(); } }),
					h("button", { class: "btn", onclick: checkBot }, icon("approve"), "Check")),
					h("span", {}, tr("On Telegram, talk to @BotFather, send /newbot and paste the token here. It goes to the secrets (Models & keys), never to the trigger's file."), " ", tgOut)),
				lab("Who may talk to it", h("input", { class: "input mono", value: tg.allow, placeholder: "123456789, @maria", oninput: (e) => { tg.allow = e.target.value; } }),
					"Chat or user ids and @usernames, separated by commas; * lets anyone in. Whoever is not on the list gets a short reply with their id, to add here."),
				h("label", { class: "toggle field" }, h("input", { type: "checkbox", checked: tg.webhook ? "checked" : null, onchange: (e) => { tg.webhook = e.target.checked; } }),
					"Receive by webhook (needs forja.public-url with HTTPS). Off: the bot asks Telegram for messages, works on any machine."),
				h("p", { class: "small muted" }, "Each chat is a conversation of its own; /novo starts over. Actions that need a yes come with Approve and Decline buttons."));
		}
		function renderSched() {
			msgBox.style.display = kind === "telegram" ? "none" : "";
			if (kind === "telegram") { sched.replaceChildren(renderTelegram()); return; }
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
			h("div", { class: "seg", style: { margin: "6px 0 10px" } }, [["schedule", "On a schedule"], ["webhook", "When called (webhook)"], ["telegram", "Telegram bot"]].map(([k, l]) =>
				h("a", { class: k === kind ? "on" : "", href: "javascript:void 0", onclick: (e) => { kind = k; e.target.parentNode.querySelectorAll("a").forEach((a) => a.classList.toggle("on", a === e.target)); renderSched(); } }, l))),
			sched,
			msgBox,
			h("label", { class: "toggle field" }, h("input", { type: "checkbox", checked: d.enabled ? "checked" : null, onchange: (e) => { d.enabled = e.target.checked; } }), "On"),
			h("div", { class: "row", style: { gap: "8px", marginTop: "10px" } },
				h("button", { need: "editor", class: "btn primary", onclick: save }, icon("save"), "Save"),
				isNew ? null : h("button", { need: "editor", class: "btn danger ghost", onclick: del }, icon("trash"), "Delete")));
		msgBox.append(lab("Message", h("textarea", { class: "input", rows: 3, placeholder: "e.g. Summarize the orders of {{date}}.", oninput: (e) => { d.text = e.target.value; } }, d.text || ""),
			"What the agent receives. {{body}} is the webhook's body, {{date}} today's date, {{now}} date and time. Empty = the body as it came."));
		renderSched();
		editor.replaceChildren(box);
		box.scrollIntoView({ behavior: "smooth", block: "start" });

		async function save() {
			const body = { name: d.name, description: d.description, agent: d.agent || null, flow: d.flow || null,
				schedule: kind === "schedule" ? d.schedule : null, text: d.text, enabled: d.enabled, token: d.token || null,
				telegram: kind === "telegram" ? { token: tg.token || null, secret: tg.secret, allow: tg.allow.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean), webhook: tg.webhook || null } : null };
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
