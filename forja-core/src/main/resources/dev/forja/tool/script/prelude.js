// What a Forja tool script sees: tool(), toolset(), http, fetch, secret, store, tools, ask, log.
// Every call to the outside goes through __host, a Java object that does it and answers in JSON.
(function () {
	"use strict";
	const host = globalThis.__host;
	delete globalThis.__host;
	for (const k of ["Java", "Polyglot", "Packages", "java", "javax", "load", "loadWithNewGlobal", "print", "printErr", "quit", "exit"]) {
		try { delete globalThis[k]; } catch { /* not there */ }
	}
	const defs = [];
	let set = {};
	const text = (x) => {
		if (typeof x === "string") return x;
		if (x instanceof Error) return x.stack || String(x);
		try { return JSON.stringify(x); } catch { return String(x); }
	};

	globalThis.toolset = (d) => { set = d || {}; };
	globalThis.tool = (d) => {
		if (!d || typeof d.name !== "string" || !/^[A-Za-z_][A-Za-z0-9_]{0,60}$/.test(d.name)) {
			throw new Error("tool({ name, description, params, run }): the name is made of letters, digits and _ (e.g. convertCurrency)");
		}
		if (typeof d.run !== "function") throw new Error(`tool '${d.name}' needs a run(args) function`);
		if (defs.some((x) => x.name === d.name)) throw new Error(`two tools named '${d.name}' in this file`);
		defs.push(d);
	};

	// ---------- the web ----------
	const response = (raw) => {
		const o = JSON.parse(raw);
		const lower = Object.fromEntries(Object.entries(o.headers || {}).map(([k, v]) => [k.toLowerCase(), v]));
		return {
			status: o.status, ok: o.status >= 200 && o.status < 300, headers: lower,
			text: () => o.body,
			json: () => {
				try { return JSON.parse(o.body); }
				catch { throw new Error(`HTTP ${o.status}: the answer is not JSON: ${String(o.body).slice(0, 200)}`); }
			},
		};
	};
	const http = {
		request({ method = "GET", url, headers = {}, body, query, timeout = 20000 } = {}) {
			if (!url) throw new Error("http.request needs a url");
			url = String(url);
			if (query) {
				const qs = Object.entries(query).filter(([, v]) => v !== undefined && v !== null)
					.map(([k, v]) => encodeURIComponent(k) + "=" + encodeURIComponent(String(v))).join("&");
				if (qs) url += (url.includes("?") ? "&" : "?") + qs;
			}
			const json = body !== undefined && body !== null && typeof body !== "string";
			if (json && !Object.keys(headers).some((k) => k.toLowerCase() === "content-type")) headers = { ...headers, "Content-Type": "application/json" };
			return response(host.http(String(method).toUpperCase(), url, JSON.stringify(headers || {}),
				body === undefined || body === null ? null : json ? JSON.stringify(body) : String(body), Number(timeout)));
		},
		get: (url, o = {}) => http.request({ ...o, url, method: "GET" }),
		delete: (url, o = {}) => http.request({ ...o, url, method: "DELETE" }),
		post: (url, body, o = {}) => http.request({ ...o, url, body, method: "POST" }),
		put: (url, body, o = {}) => http.request({ ...o, url, body, method: "PUT" }),
		patch: (url, body, o = {}) => http.request({ ...o, url, body, method: "PATCH" }),
	};
	globalThis.http = http;
	globalThis.fetch = async (url, init = {}) => {
		let headers = init.headers || {};
		if (typeof headers.forEach === "function" && !Array.isArray(headers) && typeof headers.entries === "function") headers = Object.fromEntries(headers.entries());
		const r = http.request({ url: String(url), method: init.method || "GET", headers, body: init.body });
		return {
			ok: r.ok, status: r.status,
			headers: { get: (k) => r.headers[String(k).toLowerCase()] ?? null },
			text: async () => r.text(), json: async () => r.json(),
		};
	};

	// ---------- keys, memory, other tools, models ----------
	globalThis.secret = (name) => {
		const v = host.secret(String(name));
		if (v === null || v === undefined) throw new Error(`The secret '${name}' is not set: add it in Models & keys > Keys`);
		return v;
	};
	globalThis.store = {
		get(key, fallback = null) { const v = host.kvGet(String(key)); return v === null || v === undefined ? fallback : JSON.parse(v); },
		set(key, value) { host.kvSet(String(key), JSON.stringify(value === undefined ? null : value)); return value; },
		delete(key) { host.kvDelete(String(key)); },
		keys(prefix = "") { return JSON.parse(host.kvList(String(prefix))); },
	};
	globalThis.tools = {
		call(name, args = {}) {
			const out = host.callTool(String(name), JSON.stringify(args || {}));
			try { return JSON.parse(out); } catch { return out; }
		},
	};
	globalThis.ask = (prompt, o = {}) => host.ask(String(prompt), String(o.model || ""), String(o.system || ""));
	const say = (level) => (...a) => host.log(level, a.map(text).join(" "));
	globalThis.log = say("info");
	globalThis.console = { log: say("info"), info: say("info"), debug: say("info"), warn: say("warn"), error: say("error") };

	// ---------- what Java calls ----------
	const TYPES = ["string", "number", "integer", "boolean", "object", "array"];
	const param = (name, p) => {
		if (typeof p === "string") { // "number: the amount"  or  "string?: optional"
			const m = p.match(/^\s*([a-z]+)(\?)?\s*(?::\s*(.*))?$/s);
			if (!m || !TYPES.includes(m[1])) throw new Error(`param '${name}': write "type: description", type one of ${TYPES.join(", ")}`);
			return { name, type: m[1], description: m[3] || "", required: !m[2] };
		}
		const type = p.type || "string";
		if (!TYPES.includes(type)) throw new Error(`param '${name}': type must be one of ${TYPES.join(", ")}`);
		return { name, type, description: p.description || "", required: !(p.optional === true || p.required === false),
			enum: Array.isArray(p.enum) ? p.enum.map(String) : null, items: p.items || null };
	};
	let out, err, done = false;
	Object.defineProperties(globalThis, {
		__declared: { value: () => JSON.stringify({
			description: set.description || "",
			tools: defs.map((d) => ({ name: d.name, description: d.description || "", approval: !!d.approval,
				params: Object.entries(d.params || {}).map(([n, p]) => param(n, p)) })),
		}) },
		__start: { value: (name, argsJson) => {
			const d = defs.find((x) => x.name === name);
			if (!d) throw new Error(`There is no tool named '${name}' in this file`);
			out = undefined; err = undefined; done = false;
			try {
				const r = d.run(JSON.parse(argsJson || "{}"));
				if (r && typeof r.then === "function") r.then((v) => { out = v; done = true; }, (e) => { err = e; done = true; });
				else { out = r; done = true; }
			}
			catch (e) { err = e; done = true; }
		} },
		__finish: { value: () => {
			if (!done) throw new Error("The tool returned a promise that never settled: only fetch, http and plain values can be awaited");
			if (err !== undefined) throw err;
			return out === undefined || out === null ? "" : typeof out === "string" ? out : JSON.stringify(out);
		} },
	});
})();
