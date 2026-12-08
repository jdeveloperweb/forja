// Talks to /forja/api. Runs come back as Server-Sent Events over a POST, read with fetch.
const BASE = "api";

async function call(method, path, body) {
	const res = await fetch(`${BASE}${path}`, {
		method,
		headers: body !== undefined ? { "Content-Type": "application/json" } : {},
		body: body !== undefined ? JSON.stringify(body) : undefined,
	});
	const text = await res.text();
	const data = text ? JSON.parse(text) : null;
	if (!res.ok) { const err = new Error((data && data.error) || `${res.status} ${res.statusText}`); err.body = data; err.status = res.status; throw err; }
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
		? { headers: { Accept: "text/event-stream" }, signal }
		: { method: "POST", headers: { "Content-Type": "application/json", Accept: "text/event-stream" }, body: JSON.stringify(body), signal });
	if (!res.ok || !res.body) throw new Error(`${res.status} ${res.statusText}`);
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
