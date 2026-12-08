// Forja tool scripts: what a .ts file in tools/ can use. Types are checked by your editor and
// stripped before running; the code runs in a sandbox with no files, processes or Java.
//
// A file is one toolset (put it on an agent by the file name); each tool() is one function
// the model can call. Return any value: strings go back as they are, the rest as JSON.
//
//   toolset({ description: "Money: currencies and conversions" });
//
//   tool({
//     name: "convert",
//     description: "Converts an amount between currencies at today's rate",
//     params: {
//       amount: "number: the amount to convert",
//       from: "string: ISO code of the currency, e.g. USD",
//       to: { type: "string", description: "ISO code to convert to", optional: true },
//     },
//     run({ amount, from, to = "BRL" }) {
//       const r = http.get(`https://open.er-api.com/v6/latest/${from}`).json();
//       return { amount: amount * r.rates[to], rate: r.rates[to], at: r.time_last_update_utc };
//     },
//   });

type ParamType = "string" | "number" | "integer" | "boolean" | "object" | "array";

/** "type: what it is", or "type?: what it is" when the model may leave it out. */
type ParamShort = `${ParamType}${"" | "?"}${"" | `: ${string}`}`;

interface ParamFull {
	type: ParamType;
	/** What the model must put here. The model reads it: be concrete, give an example. */
	description?: string;
	optional?: boolean;
	/** The only values allowed. */
	enum?: string[];
	/** For arrays: the type of each item, e.g. { type: "string" }. */
	items?: { type: ParamType };
}

type Param = ParamShort | ParamFull;

type ValueOf<T> = T extends "number" | "integer" ? number
	: T extends "boolean" ? boolean
	: T extends "array" ? unknown[]
	: T extends "object" ? Record<string, unknown>
	: string;

type ArgOf<P> = P extends `${infer T extends ParamType}${string}` ? ValueOf<T>
	: P extends { type: infer T } ? ValueOf<T> : unknown;

type Args<P extends Record<string, Param>> = { [K in keyof P]: ArgOf<P[K]> };

interface ToolDef<P extends Record<string, Param>> {
	/** The function name the model calls: letters, digits and _, e.g. convertCurrency. */
	name: string;
	/** The most important line: the model reads it to decide when to call this tool. */
	description: string;
	params?: P;
	/** Ask a person before each call (Playground shows Approve / Decline). */
	approval?: boolean;
	run(args: Args<P>): unknown | Promise<unknown>;
}

/** Declares a function the model can call. */
declare function tool<P extends Record<string, Param>>(def: ToolDef<P>): void;

/** Describes the whole file, shown in the Studio and to the agent builder. */
declare function toolset(def: { description: string }): void;

interface HttpResponse {
	status: number;
	ok: boolean;
	/** Header names in lowercase. */
	headers: Record<string, string>;
	text(): string;
	/** Parses the body; throws a clear error when it is not JSON. */
	json<T = any>(): T;
}

interface HttpOptions {
	headers?: Record<string, string>;
	/** Added to the URL, encoded for you. Undefined and null values are left out. */
	query?: Record<string, string | number | boolean | null | undefined>;
	/** Milliseconds, 20000 by default. */
	timeout?: number;
}

/** Synchronous HTTP: no await needed. Objects in body are sent as JSON. */
declare const http: {
	get(url: string, options?: HttpOptions): HttpResponse;
	delete(url: string, options?: HttpOptions): HttpResponse;
	post(url: string, body?: unknown, options?: HttpOptions): HttpResponse;
	put(url: string, body?: unknown, options?: HttpOptions): HttpResponse;
	patch(url: string, body?: unknown, options?: HttpOptions): HttpResponse;
	request(options: HttpOptions & { method?: string; url: string; body?: unknown }): HttpResponse;
};

/** The familiar fetch, for code written that way (it is http underneath). */
declare function fetch(url: string, init?: { method?: string; headers?: Record<string, string>; body?: unknown }): Promise<{
	ok: boolean;
	status: number;
	headers: { get(name: string): string | null };
	text(): Promise<string>;
	json<T = any>(): Promise<T>;
}>;

/** A key saved in Models & keys > Keys (or an environment variable). Throws when missing. */
declare function secret(name: string): string;

/** Memory of this toolset, kept between calls and restarts. Values are stored as JSON. */
declare const store: {
	get<T = any>(key: string, fallback?: T): T;
	set<T>(key: string, value: T): T;
	delete(key: string): void;
	keys(prefix?: string): string[];
};

/** Any other tool of this Forja, by its function name: webSearch, now, weather, a tool of yours… */
declare const tools: {
	call(name: string, args?: Record<string, unknown>): any;
};

/** Asks a model and returns its answer. Without a model, the first local one. */
declare function ask(prompt: string, options?: { model?: string; system?: string }): string;

/** Shows up in the Studio when you try the tool, and in the run's x-ray. */
declare function log(...values: unknown[]): void;
