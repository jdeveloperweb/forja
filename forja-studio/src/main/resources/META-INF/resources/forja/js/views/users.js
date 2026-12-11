// People and what they did: sign in, change your password, Users (admin) and the Audit trail (admin).
import { t as tr, tExact, lang, setLang, LANGS } from "../i18n.js";
import { api } from "../api.js";
import { h, icon, mark, toast, modal } from "../ui.js";
import { me, can, ROLES, ROLE_LABEL, ROLE_HINT } from "../access.js";

const enc = encodeURIComponent;

function when(ms) {
	if (!ms) return "–";
	return new Date(ms).toLocaleString(lang === "pt" ? "pt-BR" : undefined, { dateStyle: "short", timeStyle: "short" });
}

export function hhmm(ms) {
	return new Date(ms).toLocaleTimeString(lang === "pt" ? "pt-BR" : undefined, { hour: "2-digit", minute: "2-digit" });
}

/** "admin", "api", "trigger:daily", "local": the name to show for whoever did something. */
export function actorName(a) {
	if (!a) return "?";
	if (a.startsWith("trigger:")) return tr(`trigger ${a.slice(8)}`);
	if (a === "local") return tExact("local (no login)");
	return a;
}

const VIA = { session: "", basic: "HTTP Basic", password: "master password", "api-key": "API key", open: "", webhook: "webhook", schedule: "schedule", login: "" };

// ---------------------------------------------------------------- full-screen cards
function screen(...content) {
	document.querySelector(".us-screen")?.remove();
	document.body.classList.add("us-auth");
	const langs = h("div", { class: "us-langs" }, Object.entries(LANGS).map(([code, label]) => h("button", {
		class: code === lang ? "on" : "", onclick: () => { setLang(code); location.reload(); },
	}, label)));
	const el = h("div", { class: "us-screen" }, h("div", { class: "card us-card" },
		h("div", { class: "us-brand" }, mark(), h("div", {}, h("b", {}, "Forja"), h("small", {}, "agent studio"))),
		content, langs));
	document.body.append(el);
	return el;
}

/** The login screen: name and password with users; only the password when there is one password. */
export function loginScreen() {
	const users = me.mode === "users";
	const name = h("input", { class: "input", name: "username", autocomplete: "username", placeholder: "your user name" });
	const pass = h("input", { class: "input", type: "password", name: "password", autocomplete: "current-password", placeholder: users ? "your password" : "the Studio password" });
	const err = h("div", { class: "us-err", role: "alert" });
	const btn = h("button", { class: "btn primary us-wide", type: "submit" }, "Sign in");
	const form = h("form", { class: "us-form", onsubmit: async (e) => {
		e.preventDefault();
		err.textContent = "";
		btn.disabled = true;
		try {
			const r = await api.post("/auth/login", { name: users ? name.value.trim() : "", password: pass.value });
			if (r.user?.mustChange) { Object.assign(me, r); passwordScreen(true); return; }
			location.reload();
		}
		catch (ex) { err.textContent = tr(ex.message); pass.select(); btn.disabled = false; }
	} },
		users ? h("label", { class: "field" }, h("span", {}, "User"), name) : null,
		h("label", { class: "field" }, h("span", {}, "Password"), pass),
		err, btn);
	screen(h("h1", { class: "us-title" }, "Sign in"),
		h("p", { class: "muted" }, users ? "Each person has their own user: what they do is written in the audit trail." : "This Studio is protected by a password (forja.password)."),
		form,
		h("p", { class: "small muted us-foot" }, users ? "Forgot it? An admin resets it in Users. The master password (forja.password) also signs in, as admin." : "Lost it? ./forja.sh password sets a new one on the server."));
	setTimeout(() => (users ? name : pass).focus(), 0);
}

/** Choose a new password: forced after a temporary one, or from the menu. */
export function passwordScreen(forced) {
	const cur = h("input", { class: "input", type: "password", autocomplete: "current-password" });
	const next = h("input", { class: "input", type: "password", autocomplete: "new-password", minlength: "8" });
	const again = h("input", { class: "input", type: "password", autocomplete: "new-password" });
	const err = h("div", { class: "us-err", role: "alert" });
	const btn = h("button", { class: "btn primary us-wide", type: "submit" }, "Save the new password");
	let close = null;
	const form = h("form", { class: "us-form", onsubmit: async (e) => {
		e.preventDefault();
		err.textContent = "";
		if (next.value !== again.value) { err.textContent = tExact("The two new passwords are different"); return; }
		btn.disabled = true;
		try {
			await api.post("/auth/password", { current: cur.value, next: next.value });
			toast(tr("Password changed"));
			if (forced) location.reload(); else close?.();
		}
		catch (ex) { err.textContent = tr(ex.message); btn.disabled = false; }
	} },
		h("label", { class: "field" }, h("span", {}, forced ? "Temporary password" : "Current password"), cur),
		h("label", { class: "field" }, h("span", {}, "New password"), next, h("small", { class: "muted" }, "At least 8 characters.")),
		h("label", { class: "field" }, h("span", {}, "New password again"), again),
		err, btn);
	if (forced) {
		screen(h("h1", { class: "us-title" }, "Choose your password"),
			h("p", { class: "muted" }, tr(`Hello, ${me.user?.name}. The password you got was temporary: pick your own to go on.`)),
			form,
			h("button", { class: "btn ghost sm", onclick: logout }, "Sign out"));
	}
	else {
		close = modal(h("div", { class: "us-modal" }, h("h3", {}, "Change my password"), form));
	}
	setTimeout(() => cur.focus(), 0);
}

export async function logout() {
	try { await api.post("/auth/logout"); } catch { /* signed out anyway */ }
	location.hash = "#/";
	location.reload();
}

/** Who is signed in, at the foot of the menu, with Sign out. */
export function meBox() {
	const u = me.user;
	if (!u) return null;
	if (me.mode === "open") {
		return h("div", { class: "us-me open", title: "Anyone who reaches this port uses the Studio as admin. Create a user to turn the login on." },
			h("span", { class: "us-av" }, icon("team")),
			h("div", { class: "us-who" }, h("b", {}, "No login"), h("small", {}, "local mode · admin")),
			can("admin") ? h("a", { class: "btn ghost sm", href: "#/users" }, "Add users") : null);
	}
	const master = u.via === "password";
	return h("div", { class: "us-me" },
		h("span", { class: "us-av" }, (u.name || "?").slice(0, 1).toUpperCase()),
		h("div", { class: "us-who" }, h("b", { title: u.name }, u.name), h("small", {}, tExact(ROLE_LABEL[u.role] || u.role), master ? tr(" · master password") : "")),
		u.via === "session" || u.via === "basic" ? h("button", { class: "btn ghost sm", title: "Change my password", onclick: () => passwordScreen(false) }, icon("key")) : null,
		h("button", { class: "btn ghost sm", title: "Sign out", onclick: logout }, "Sign out"));
}

// ---------------------------------------------------------------- Users (admin)
function roleSelect(value, onchange, attrs = {}) {
	return h("select", { class: "input us-role", onchange: (e) => onchange(e.target.value), ...attrs },
		ROLES.slice().reverse().map((r) => h("option", { value: r, selected: r === value }, ROLE_LABEL[r])));
}

function showPassword(name, password, first) {
	const close = modal(h("div", { class: "us-modal" },
		h("h3", {}, tr(`Temporary password for ${name}`)),
		h("div", { class: "us-temp" }, h("code", {}, password),
			h("button", { class: "btn sm", onclick: async () => { await navigator.clipboard.writeText(password).catch(() => null); toast(tr("Copied")); } }, icon("clip"), "Copy")),
		h("p", { class: "small" }, "Shown only now: copy it and hand it over. At the first sign-in they choose their own."),
		h("div", { class: "row" }, h("span", { class: "grow" }),
			h("button", { class: "btn primary", onclick: () => { close(); if (first) location.reload(); } }, first ? "Go to the sign-in" : "Done"))));
}

export async function usersView() {
	const el = h("div", { class: "page" });
	el.append(h("div", { class: "page-head" },
		h("div", { class: "grow" }, h("div", { class: "eyebrow" }, "Team"), h("h1", {}, "Users and roles"),
			h("p", { class: "lede" }, "Each person signs in with their own user, and the role says what they may do. The server checks every change: a button the role does not allow is greyed out here and refused there."))));
	if (!can("admin")) { el.append(h("div", { class: "empty" }, "Only an admin sees this page.")); return el; }

	const modeNote = {
		open: ["No login yet", "Anyone who reaches this port uses the Studio as admin, as it always was. Create the first user (an admin): from then on, everyone signs in."],
		password: ["One password for everyone", "Today the password (forja.password) opens the Studio as admin. Create users to know who did what: the password keeps working as the master key, so nobody is locked out."],
		users: ["Users on", "Everyone signs in with their own user. If forja.password is set, it still signs in as admin (the master key): keep it safe, or remove it once your admins are in."],
	}[me.mode] || ["", ""];
	el.append(h("div", { class: "card pad us-mode " + me.mode }, h("b", {}, modeNote[0]), h("p", { class: "small" }, modeNote[1])));

	el.append(h("div", { class: "us-roles" }, ROLES.slice().reverse().map((r) =>
		h("div", { class: "us-rolecard" }, h("span", { class: "badge us-r-" + r }, ROLE_LABEL[r]), h("p", { class: "small" }, ROLE_HINT[r])))));

	const first = me.mode !== "users";
	const name = h("input", { class: "input", placeholder: "e.g. ana", autocomplete: "off" });
	let role = first ? "admin" : "editor";
	const pw = h("input", { class: "input", type: "password", autocomplete: "new-password", placeholder: first ? "your password (8+ characters)" : "empty = a temporary one, shown once" });
	const create = async () => {
		try {
			const r = await api.post("/users", { name: name.value.trim(), role, password: pw.value || undefined });
			toast(tr(`${r.user.name} created`));
			const opened = me.mode === "open"; // the login turns on now: this browser has to sign in
			if (r.password) showPassword(r.user.name, r.password, opened);
			else if (opened) { toast(tr("Login is on: sign in with your new user")); setTimeout(() => location.reload(), 900); return; }
			name.value = ""; pw.value = "";
			load();
		}
		catch (e) { toast(tr(e.message), true); }
	};
	el.append(h("div", { class: "card pad us-new" },
		h("h3", {}, first ? "Create the first user (admin)" : "New user"),
		first ? h("p", { class: "small muted" }, "This turns the login on. Pick your own password here, or leave it empty for a temporary one.") : null,
		h("div", { class: "us-newrow" },
			h("label", { class: "field" }, h("span", {}, "User"), name),
			h("label", { class: "field" }, h("span", {}, "Role"), roleSelect(role, (v) => { role = v; }, first ? { disabled: true, title: "The first user is an admin" } : {})),
			h("label", { class: "field" }, h("span", {}, "Password"), pw),
			h("button", { class: "btn hot", onclick: create }, icon("plus"), "Create user"))));

	const list = h("div");
	el.append(list);

	async function load() {
		const users = await api.get("/users");
		if (!users.length) { list.replaceChildren(h("div", { class: "empty" }, "No users yet.")); return; }
		const row = (u) => {
			const self = me.user?.name?.toLowerCase() === u.name.toLowerCase();
			const update = async (body, msg) => {
				try { await api.put(`/users/${enc(u.name)}`, body); toast(msg); load(); }
				catch (e) { toast(tr(e.message), true); load(); }
			};
			return h("tr", { class: u.active ? "" : "us-off" },
				h("td", { "data-l": tExact("User") }, h("b", {}, u.name), self ? h("span", { class: "badge us-you" }, "you") : null),
				h("td", { "data-l": tExact("Role") }, roleSelect(u.role, (v) => update({ role: v }, tr(`${u.name} is now ${tExact(ROLE_LABEL[v])}`)), u.active ? {} : { disabled: true })),
				h("td", { "data-l": tExact("Status") }, h("span", { class: "badge " + (u.active ? "ok" : "") }, u.active ? "active" : "deactivated"),
					u.mustChange ? h("span", { class: "badge warn", title: "Signs in with a temporary password and has to choose one" }, "temporary") : null),
				h("td", { class: "small muted", "data-l": tExact("Last sign-in") }, when(u.lastLogin)),
				h("td", { class: "small muted", "data-l": tExact("Created by") }, u.createdBy ? actorName(u.createdBy) : "–"),
				h("td", { class: "us-act" },
					h("button", { class: "btn ghost sm", title: "A new temporary password, shown once", onclick: async () => {
						if (!confirm(tr(`Reset the password of ${u.name}? Their sessions end now.`))) return;
						try { const r = await api.post(`/users/${enc(u.name)}/reset`); showPassword(u.name, r.password, false); load(); }
						catch (e) { toast(tr(e.message), true); }
					} }, icon("key"), "Reset password"),
					u.active
						? h("button", { class: "btn ghost sm danger", onclick: () => { if (confirm(tr(`Deactivate ${u.name}? They cannot sign in until reactivated; what they did stays in the audit trail.`))) update({ active: false }, tr(`${u.name} deactivated`)); } }, "Deactivate")
						: h("button", { class: "btn ghost sm", onclick: () => update({ active: true }, tr(`${u.name} reactivated`)) }, "Reactivate")));
		};
		list.replaceChildren(h("div", { class: "card us-tablewrap" }, h("table", { class: "tbl us-table" },
			h("thead", {}, h("tr", {}, ["User", "Role", "Status", "Last sign-in", "Created by", ""].map((c) => h("th", {}, c)))),
			h("tbody", {}, users.map(row)))),
		h("p", { class: "small muted", style: { marginTop: "10px" } }, "From a terminal on the server: ./forja.sh user add <name> --admin · ./forja.sh user reset <name>"));
	}
	await load();
	return el;
}

// ---------------------------------------------------------------- Audit trail (admin)
export const ACTION = {
	"agent.saved": "edited agent", "agent.deleted": "deleted agent", "agent.published": "published agent",
	"agent.unpublished": "took out of production", "agent.restored": "restored agent",
	"flow.saved": "edited flow", "flow.deleted": "deleted flow",
	"tool.saved": "edited tool", "tool.deleted": "deleted tool", "tool.called": "called tool",
	"script.saved": "edited TypeScript tool", "script.deleted": "deleted TypeScript tool",
	"trigger.saved": "saved trigger", "trigger.deleted": "deleted trigger", "trigger.fired": "fired trigger",
	"secret.changed": "changed key", "secret.deleted": "deleted key",
	"provider.changed": "changed provider", "provider.deleted": "removed provider", "profile.changed": "tuned model",
	"run.agent": "ran agent", "run.flow": "ran flow", "run.api": "called through the API", "run.cancelled": "cancelled run",
	"crivo.saved": "edited the Crivo cases of", "crivo.ran": "ran the Crivo on", "crivo.case": "added a Crivo case to",
	"memory.changed": "changed the memory of", "knowledge.changed": "changed knowledge base", "session.forgotten": "forgot a conversation of",
	"data.cleared": "cleared", "bundle.imported": "imported a bundle from a",
	"confirm.approved": "approved the action", "confirm.declined": "declined the action",
	"step.approved": "approved the flow step", "step.rejected": "stopped the flow at step",
	"user.created": "created user", "user.role": "changed the role of", "user.deactivated": "deactivated user",
	"user.activated": "reactivated user", "user.reset": "reset the password of", "password.changed": "changed their own password",
	"login": "signed in", "login.failed": "failed to sign in", "logout": "signed out",
};

const TYPES = [
	["", "Everything"], ["agent", "Agents and versions"], ["flow", "Flows"], ["tool,script", "Tools"], ["trigger", "Triggers"],
	["run", "Runs"], ["confirm,step", "Approvals"], ["secret,provider,profile", "Keys and models"], ["crivo", "Crivo"],
	["memory,knowledge,session", "Memory and knowledge"], ["data,bundle", "Data and imports"], ["user,password", "Users"],
	["login,logout", "Sign-ins"],
];

function detailText(e) {
	const d = e.detail;
	if (!d) return null;
	if (e.action.startsWith("user.")) return tExact(ROLE_LABEL[d] || d);
	if (e.action === "run.api" || e.action === "trigger.fired") return tExact(d);
	return d;
}

export async function auditView() {
	const el = h("div", { class: "page" });
	el.append(h("div", { class: "page-head" },
		h("div", { class: "grow" }, h("div", { class: "eyebrow" }, "Team"), h("h1", {}, "Audit trail"),
			h("p", { class: "lede" }, "Who did what, and when: edits, versions put in production, keys changed (never their values), approvals, runs, sign-ins. Calls with the API key show up as api; triggers as trigger and their name."))));
	if (!can("admin")) { el.append(h("div", { class: "empty" }, "Only an admin sees this page.")); return el; }

	const state = { actor: "", action: "", target: "", page: 0, size: 50 };
	const actor = h("select", { class: "input", onchange: (e) => { state.actor = e.target.value; state.page = 0; load(); } });
	const type = h("select", { class: "input", onchange: (e) => { state.action = e.target.value; state.page = 0; load(); } },
		TYPES.map(([v, l]) => h("option", { value: v }, l)));
	let timer;
	const target = h("input", { class: "input", placeholder: "agent, flow, key…", oninput: (e) => { clearTimeout(timer); timer = setTimeout(() => { state.target = e.target.value.trim(); state.page = 0; load(); }, 300); } });
	el.append(h("div", { class: "card pad us-filters" },
		h("label", { class: "field" }, h("span", {}, "Person"), actor),
		h("label", { class: "field" }, h("span", {}, "Type"), type),
		h("label", { class: "field" }, h("span", {}, "Target"), target)));
	const body = h("div");
	el.append(body);

	async function load() {
		const q = new URLSearchParams({ page: state.page, size: state.size });
		if (state.actor) q.set("actor", state.actor);
		if (state.action) q.set("action", state.action);
		if (state.target) q.set("target", state.target);
		let r;
		try { r = await api.get(`/audit?${q}`); }
		catch (e) { body.replaceChildren(h("div", { class: "empty" }, e.message)); return; }
		const keep = state.actor;
		actor.replaceChildren(h("option", { value: "" }, "Everyone"), ...r.actors.map((a) => h("option", { value: a, selected: a === keep }, actorName(a))));
		const pages = Math.max(1, Math.ceil(r.total / r.size));
		const nav = h("div", { class: "row us-pager" },
			h("span", { class: "small muted grow" }, tr(`Page ${r.page + 1} of ${pages} · ${r.total} events`)),
			h("button", { class: "btn sm", disabled: r.page === 0, onclick: () => { state.page--; load(); } }, "Newer"),
			h("button", { class: "btn sm", disabled: r.page + 1 >= pages, onclick: () => { state.page++; load(); } }, "Older"));
		if (!r.items.length) { body.replaceChildren(h("div", { class: "empty" }, "Nothing here yet: changes show up as they happen."), nav); return; }
		body.replaceChildren(h("div", { class: "card us-tablewrap" }, h("table", { class: "tbl us-table us-audit" },
			h("thead", {}, h("tr", {}, ["When", "Who", "What", "From"].map((c) => h("th", {}, c)))),
			h("tbody", {}, r.items.map((e) => h("tr", { class: e.action === "login.failed" ? "us-bad" : "" },
				h("td", { class: "small mono", "data-l": tExact("When") }, when(e.at)),
				h("td", { "data-l": tExact("Who") }, h("b", {}, actorName(e.actor)), VIA[e.via] ? h("small", { class: "muted" }, " · ", VIA[e.via]) : null),
				h("td", { "data-l": tExact("What") }, h("span", {}, ACTION[e.action] || e.action), e.target ? [" ", h("b", {}, e.target)] : null,
					detailText(e) ? h("small", { class: "muted" }, " · ", detailText(e)) : null),
				h("td", { class: "small muted mono", "data-l": tExact("From") }, e.ip || "–")))))), nav);
	}
	await load();
	return el;
}

// ---------------------------------------------------------------- who answered
/** "Ana approved at 14:02": a line for one decision. */
export function decisionText(d) {
	const who = actorName(d.by);
	return d.approved ? tr(`${who} approved at ${hhmm(d.at)}`) : tr(`${who} declined at ${hhmm(d.at)}`);
}

let pendingFill = null;
/** Fills every [data-decision] on the page with who answered it, in one call. */
export function fillDecisions() {
	clearTimeout(pendingFill);
	pendingFill = setTimeout(async () => {
		const spots = [...document.querySelectorAll("[data-decision]:not([data-done])")];
		if (!spots.length) return;
		const ids = [...new Set(spots.map((s) => s.dataset.decision))];
		let found = [];
		try { found = await api.get(`/decisions?ids=${enc(ids.join(","))}`); } catch { return; }
		const byId = Object.fromEntries(found.map((d) => [d.id, d]));
		for (const s of spots) {
			const d = byId[s.dataset.decision];
			s.dataset.done = "1";
			if (d) { s.textContent = decisionText(d); s.classList.add(d.approved ? "yes" : "no"); }
		}
	}, 60);
}
