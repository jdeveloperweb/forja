// Talks to /forja/api. Runs come back as Server-Sent Events over a POST, read with fetch.
import { t as tr, tExact } from "./i18n.js";
import { ROLE_LABEL } from "./access.js";
const BASE = "api";

// Sent on every call of the Studio: a 401 then opens the login screen, not the browser's password box.
export const STUDIO = { "X-Forja-Studio": "1" };

/** Signed out, or a temporary password to replace: the app shows the right screen. */
export const onAuth = { lost: null };

async function call(method, path, body) {
	const res = await fetch(`${BASE}${path}`, {
		method,
		headers: body !== undefined ? { "Content-Type": "application/json", ...STUDIO } : { ...STUDIO },
		body: body !== undefined ? JSON.stringify(body) : undefined,
	});
	const text = await res.text();
	let data = null;
	try { data = text ? JSON.parse(text) : null; } catch { data = { error: text.slice(0, 200) }; }
	if (!res.ok) {
		if ((res.status === 401 && data?.login) || data?.code === "password-change") onAuth.lost?.(data);
		const msg = data?.need ? tr(`Your role (${tExact(ROLE_LABEL[data.role] || data.role)}) cannot do this: it needs ${tExact(ROLE_LABEL[data.need] || data.need)}`) : data?.error;
		const err = new Error(msg || `${res.status} ${res.statusText}`); err.body = data; err.status = res.status; throw err;
	}
	return data;
}

export const api = {
	get: (p) => call("GET", p),
	post: (p, b = {}) => call("POST", p, b),
	put: (p, b) => call("PUT", p, b),
	del: (p) => call("DELETE", p),
};

/**
 * Calls onEvent({type, t, data}) for each event, until the stream ends. With a body it
 * POSTs; with none (null) it GETs, as when following a run that is already going.
 */
export async function stream(path, body, onEvent, signal) {
	const res = await fetch(`${BASE}${path}`, body == null
		? { headers: { Accept: "text/event-stream", ...STUDIO }, signal }
		: { method: "POST", headers: { "Content-Type": "application/json", Accept: "text/event-stream", ...STUDIO }, body: JSON.stringify(body), signal });
	if (!res.ok || !res.body) {
		const data = await res.json().catch(() => null);
		if (res.status === 401 && data?.login) onAuth.lost?.(data);
		throw new Error(data?.error || `${res.status} ${res.statusText}`);
	}
	const reader = res.body.getReader();
	const decoder = new TextDecoder();
	let buffer = "";
	for (;;) {
		const { value, done } = await reader.read();
		if (done) break;
		buffer += decoder.decode(value, { stream: true });
		let cut;
		while ((cut = buffer.indexOf("\n\n")) >= 0) {
			const chunk = buffer.slice(0, cut);
			buffer = buffer.slice(cut + 2);
			const data = chunk.split("\n").filter((l) => l.startsWith("data:")).map((l) => l.slice(5)).join("\n");
			if (data) onEvent(JSON.parse(data));
		}
	}
}
