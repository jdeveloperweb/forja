// Who is signed in and what their role lets them do. The server checks every change too:
// this only greys out what would be refused anyway.

/** Roles from the least to the most: each one can do what the ones before it can. */
export const ROLES = ["viewer", "approver", "editor", "admin"];

export const ROLE_LABEL = { viewer: "Viewer", approver: "Approver", editor: "Editor", admin: "Admin" };

export const ROLE_HINT = {
	viewer: "Sees everything, changes nothing.",
	approver: "Sees everything and answers the actions waiting for a yes.",
	editor: "Builds and runs agents, flows, tools, triggers and the Crivo.",
	admin: "Everything: publishes versions, keys, imports, people and the audit trail.",
};

/** What GET /auth/me said: mode (open, password, users) and the user (null when nobody). */
export const me = { mode: "open", user: null, demo: false };

export function setMe(m) {
	Object.assign(me, m);
}

export function role() {
	return me.user?.role || (me.mode === "open" ? "admin" : "viewer");
}

/** Whether the person signed in has at least this role. */
export function can(need) {
	return ROLES.indexOf(role()) >= ROLES.indexOf(need);
}
