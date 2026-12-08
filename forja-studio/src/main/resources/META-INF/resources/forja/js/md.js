// A small Markdown renderer for agent answers: code blocks with colors and a copy button, inline
// code, bold, italic, links, headings, lists, quotes and tables. It only builds DOM nodes (never
// innerHTML), so whatever a model writes is shown, never run. It also renders a half-written
// answer while it streams: an open ``` fence is drawn as a code block that is still growing.
import { t as tr } from "./i18n.js";

const el = (tag, cls, ...kids) => {
	const n = document.createElement(tag);
	if (cls) n.className = cls;
	for (const k of kids) if (k != null) n.append(k);
	return n;
};

const KEYWORDS = new Set(("abstract as async await boolean break case catch class const continue debugger def default delete do elif else enum "
	+ "except export extends false final finally fn for from func function get if implements import in instanceof interface is lambda let "
	+ "match mut new nil None null number of package pass private protected pub public raise readonly return self set static string "
	+ "struct super switch this throw throws True true try type typeof undefined val var void while with yield False").split(" "));

// One pass, in order: comment, string, number, word, anything else.
const TOKEN = /(\/\/[^\n]*|#[^\n]*|\/\*[\s\S]*?\*\/|--[^\n]*)|("(?:\\.|[^"\\\n])*"?|'(?:\\.|[^'\\\n])*'?|`(?:\\.|[^`\\])*`?)|(\b\d[\d_]*(?:\.\d+)?(?:e[+-]?\d+)?\b)|([A-Za-z_$][\w$]*)|([\s\S])/g;

/** Colors code without a parser: good enough to read, and safe on any language. */
function highlight(code, lang) {
	const frag = document.createDocumentFragment();
	const hashComments = /^(py|python|sh|bash|shell|zsh|yaml|yml|toml|ruby|rb|r|dockerfile|make)$/i.test(lang || "");
	const dashComments = /^(sql|lua|haskell|hs)$/i.test(lang || "");
	let plain = "";
	const flush = () => { if (plain) { frag.append(plain); plain = ""; } };
	const span = (cls, text) => { flush(); frag.append(el("span", cls, text)); };
	let m, prev = "";
	const re = new RegExp(TOKEN);
	while ((m = re.exec(code))) {
		const [all, comment, str, num, word] = m;
		if (comment) {
			const isHash = comment.startsWith("#"), isDash = comment.startsWith("--");
			if ((isHash && !hashComments) || (isDash && !dashComments)) {
				// not a comment in this language: give back all but the first character
				plain += comment[0];
				re.lastIndex = m.index + 1;
				continue;
			}
			span("tk-c", comment);
		} else if (str) span("tk-s", str);
		else if (num) span("tk-n", num);
		else if (word) {
			if (KEYWORDS.has(word)) span("tk-k", word);
			else if (code[re.lastIndex] === "(") span("tk-f", word);
			else if (/^[A-Z]/.test(word) && prev !== ".") span("tk-t", word);
			else plain += word;
		} else plain += all;
		prev = all.trim() ? all : prev;
	}
	flush();
	return frag;
}

function codeBlock(code, lang, open) {
	const pre = el("pre", "md-code");
	pre.append(el("code", null, highlight(code, lang)));
	const copy = el("button", "md-copy", tr("Copy"));
	copy.type = "button";
	copy.onclick = async () => {
		try { await navigator.clipboard.writeText(code); copy.textContent = tr("Copied"); }
		catch { copy.textContent = tr("Select and copy"); }
		setTimeout(() => (copy.textContent = tr("Copy")), 1600);
	};
	const head = el("div", "md-code-head", el("span", null, lang || tr("code")), open ? el("span", "md-writing", tr("writing…")) : copy);
	return el("div", "md-block", head, pre);
}

const INLINE = /(`+)([\s\S]*?)\1|\*\*([^*]+)\*\*|__([^_]+)__|(?<![\w*])\*([^*\s][^*]*?)\*(?!\w)|(?<![\w_])_([^_\s][^_]*?)_(?![\w])|\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)|(https?:\/\/[^\s<>()]+[^\s<>().,;:!?'"])/g;

function inline(text) {
	const frag = document.createDocumentFragment();
	let last = 0, m;
	const re = new RegExp(INLINE); // its own copy: this function calls itself
	while ((m = re.exec(text))) {
		if (m.index > last) frag.append(text.slice(last, m.index));
		const [, ticks, code, b1, b2, i1, i2, label, href, bare] = m;
		if (ticks) frag.append(el("code", null, code));
		else if (b1 || b2) frag.append(el("strong", null, inline(b1 || b2)));
		else if (i1 || i2) frag.append(el("em", null, inline(i1 || i2)));
		else {
			const a = el("a", null, label ? inline(label) : bare);
			a.href = href || bare; a.target = "_blank"; a.rel = "noopener noreferrer";
			frag.append(a);
		}
		last = re.lastIndex;
	}
	if (last < text.length) frag.append(text.slice(last));
	return frag;
}

const isTableRow = (l) => /^\s*\|.*\|\s*$/.test(l);
const cells = (l) => l.trim().replace(/^\||\|$/g, "").split("|").map((c) => c.trim());

/** Renders Markdown into a fragment. */
export function markdown(src) {
	const out = document.createDocumentFragment();
	const lines = String(src ?? "").replace(/\r\n?/g, "\n").split("\n");
	let i = 0;
	let para = [];
	const endPara = () => {
		if (!para.length) return;
		const p = el("p");
		para.forEach((l, k) => { if (k) p.append(el("br")); p.append(inline(l)); });
		out.append(p);
		para = [];
	};
	while (i < lines.length) {
		const line = lines[i];
		const fence = line.match(/^\s*(```+|~~~+)\s*([\w+#.-]*)\s*$/);
		if (fence) {
			endPara();
			const body = [];
			i++;
			while (i < lines.length && !lines[i].trim().startsWith(fence[1])) body.push(lines[i++]);
			const open = i >= lines.length;
			i++;
			out.append(codeBlock(body.join("\n"), fence[2], open));
			continue;
		}
		if (!line.trim()) { endPara(); i++; continue; }
		const head = line.match(/^(#{1,6})\s+(.*)$/);
		if (head) { endPara(); out.append(el("h" + Math.min(6, head[1].length + 2), "md-h", inline(head[2].replace(/\s#+\s*$/, "")))); i++; continue; }
		if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) { endPara(); out.append(el("hr")); i++; continue; }
		if (/^\s*>/.test(line)) {
			endPara();
			const q = [];
			while (i < lines.length && /^\s*>/.test(lines[i])) q.push(lines[i++].replace(/^\s*>\s?/, ""));
			out.append(el("blockquote", null, markdown(q.join("\n"))));
			continue;
		}
		if (isTableRow(line) && i + 1 < lines.length && /^\s*\|?\s*:?-{2,}/.test(lines[i + 1])) {
			endPara();
			const table = el("table", "md-table");
			const tr0 = el("tr");
			cells(line).forEach((c) => tr0.append(el("th", null, inline(c))));
			table.append(el("thead", null, tr0));
			const tbody = el("tbody");
			i += 2;
			while (i < lines.length && isTableRow(lines[i])) {
				const r = el("tr");
				cells(lines[i++]).forEach((c) => r.append(el("td", null, inline(c))));
				tbody.append(r);
			}
			table.append(tbody);
			out.append(el("div", "md-table-wrap", table));
			continue;
		}
		const item = line.match(/^(\s*)([-*+]|\d+[.)])\s+(.*)$/);
		if (item) {
			endPara();
			const ordered = /\d/.test(item[2]);
			const list = el(ordered ? "ol" : "ul");
			if (ordered && parseInt(item[2], 10) !== 1) list.start = parseInt(item[2], 10);
			while (i < lines.length) {
				const m = lines[i].match(/^(\s*)([-*+]|\d+[.)])\s+(.*)$/);
				if (!m || /\d/.test(m[2]) !== ordered) break;
				const li = el("li", null, inline(m[3]));
				i++;
				// lines indented under the item belong to it
				while (i < lines.length && /^\s{2,}\S/.test(lines[i]) && !/^\s*([-*+]|\d+[.)])\s+/.test(lines[i])) { li.append(el("br"), inline(lines[i].trim())); i++; }
				list.append(li);
			}
			out.append(list);
			continue;
		}
		para.push(line);
		i++;
	}
	endPara();
	return out;
}

/** Puts rendered Markdown into an element, replacing what was there. */
export function renderInto(target, src) {
	target.classList.add("md");
	target.replaceChildren(markdown(src));
}
