# Reddit r/java

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: o r/java tira post que é só propaganda. O texto precisa ser técnico: decisões de projeto, código, o que deu errado. Nada de "estrelinha por favor". Se o post for removido, o mesmo texto serve para o r/SpringBoot ou como artigo no dev.to com link no sub.

---

**Title:**

```
Building an agent runtime on Spring AI 2.1 and Java 21: what it took to make 7B models reliable
```

**Text:**

I've been building Forja, an open-source (Apache-2.0) agent studio and runtime on Java 21, Spring Boot 4.2 and Spring AI 2.1. A few design decisions that might interest people doing AI on the JVM:

**Agents are records, loaded from YAML.** `AgentSpec` holds models (chat, router, reasoning, vision, embedding), memory, tools, `confirm`, MCP servers, knowledge bases, a team of sub-agents and options. They live in git, and the studio edits the same files.

**Tools are Spring beans.**

```java
@Toolset(name = "notes", description = "Write down and find notes")
public class NotesTools {
    @Tool(description = "Save a note")
    public String saveNote(@ToolParam(description = "the content of the note") String text) { ... }
}
```

Any agent plugs it in with `tools: [notes]`. Add `forja-studio` to your Spring Boot app and your own beans become agent tools, next to the built-in ones.

**The run loop owns the reliability rules, not the prompt.** Small models lie about tools. So `AgentRunner` holds the reply when an agent declared `mustUse: [runCode]` until the last call of that tool passed, sends the real error back (up to 3 tries) and fails the run after that. An interceptor (`ToolGuard`) turns calls listed in `confirm` into pending approvals instead of executing them, and stops loops of identical calls. Another one repairs malformed tool calls.

**User code runs in GraalJS, not in the JVM's trust zone.** TypeScript tools (transpiled with sucrase) run in a fresh polyglot context per call, with no host IO, no threads, no Java access, a watchdog for time, and a small API (`http`, `fetch`, `secret`, `store`, `tools.call`, `ask`). The code runner for the `coder` agent uses the same sandbox; the code returns `[{ case, got, expected }]` and a wrong check fails the call.

**Evals are part of the runtime.** The Crivo runs an agent's YAML cases through the real `AgentRunner`, scores the trace (tools, argument regexes, answer, gates like "the tool's last call passed", language, time, an LLM judge) and ranks models. `POST /forja/api/crivo/{agent}/check` returns 200/422, so it fits a CI step.

**Compatible endpoints.** Controllers that speak the OpenAI Chat Completions and Anthropic Messages formats (with SSE streaming), so any SDK can call an agent by name.

Other choices: SQLite for runs, memory and keys (one file in a volume); virtual threads; a dependency-free vanilla JS UI served from the jar; Jackson 3.

Repo: https://github.com/jdeveloperweb/forja

I'd like feedback from people using Spring AI in production: is embedding an agent runtime as a library the right shape, or would you rather run it as a separate service? And what's missing for that (Micrometer metrics, structured output with JSON Schema and versioned agents are being built now)?
