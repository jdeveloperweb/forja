# Show HN

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: poste num dia útil, entre 8h e 10h da manhã no horário de Nova York (9h–11h em Brasília). Link direto para o repositório. Fique por perto nas primeiras 3 horas para responder. Não peça votos a ninguém.

---

**Title** (≤ 80 caracteres):

```
Show HN: Forja – AI agents that don't fake results, on small local models
```

Alternativas:

```
Show HN: Forja – Open-source agent studio that catches 7B models faking tool use
Show HN: Forja – Self-hosted agent studio in Java/Spring, built for small models
```

**URL:** https://github.com/jdeveloperweb/forja

**Text:**

I've been building agents on 7B models running on a CPU-only VPS, and the main problem wasn't speed. It was that small models make things up about their own work. Ask one to write and test a CPF validator (Brazil's tax ID) and it answers "I ran the tests, they pass" without calling the code runner at all. Or it calls it, gets an error, and replies as if it had worked.

Forja is the agent studio I built around that problem. Agents are YAML files; you build them in a web UI, watch every step of the loop live, and serve them behind OpenAI- and Anthropic-compatible endpoints. The parts that deal with small models:

- `mustUse: [runCode]`: the answer is held back until the *last* call of that tool passed. If it didn't, the agent gets the real error and tries again (up to 3 times); after that the run fails instead of returning a confident wrong answer.
- If the agent writes code in its reply instead of calling the runner, Forja runs that code itself. Passes: the answer stands. Fails: the error goes back to the agent.
- The code proves itself with checks: it returns `[{ case, got, expected }]`, and one wrong check fails the run. "It ran" becomes "it gave the right answers".
- Actions listed in `confirm` (send a message, save, pay) are not executed until a human says yes; the model is told it's pending.
- Crivo, a built-in eval: per-agent YAML cases checking tools, arguments (regex), the answer, plus gates (last tool call passed, answer language, time, an LLM judge with a rubric). It runs the same agent on several models and ranks them, and there is a 200/422 endpoint for CI.

Other bits: TypeScript tools in a GraalJS sandbox (http, a key vault, a KV store), no-code HTTP tools, flows with human approval, and "export agent" gives you a standalone project with a Dockerfile. It's Java 21 / Spring Boot / Spring AI, so a Spring app can embed it and expose its own `@Toolset` beans as tools.

What it doesn't fix: a 7B model on CPU is still slow (minutes per coding task) and still gets logic wrong; the difference is that you get "not accepted, here's why" instead of a fake success. In one run, the coder agent on a 7B went from three refusals in 7 minutes to an accepted answer in 82 s once Forja ran the written code itself.

Runs with one command (`./forja.sh up`: Ollama, models, SearXNG and the studio via Docker Compose; `--domain` adds HTTPS). Apache-2.0.

I'd like to hear what would stop you from putting something like this in production, and what eval cases you'd want in the box.

---

## Respostas prontas para perguntas prováveis

**"Why not LangGraph/CrewAI?"**
Those are libraries for writing agent code in Python. Forja is closer to a studio plus runtime: agents are YAML in git, the eval runs on the same runtime as production, and it speaks the OpenAI/Anthropic APIs, so your existing clients don't change. If your team already writes LangGraph, keep it; Forja targets teams that want small models and a JVM backend.

**"Why Java?"**
Many companies that need private, on-prem agents run Spring. Forja can be a dependency of their app instead of another Python service to operate. Spring AI 2.1 gives tool calling, sessions and MCP.

**"How is the judge reliable with small models?"**
It isn't fully. The judge is one gate among several and you choose its model (`judgeModel`). The structural checks (tools, arguments, the tool result, language, time) don't depend on a model.

**"Does it phone home?"**
With Ollama, everything runs on your machine. Paid providers are only called if you add a key to an agent. Web search goes to your own SearXNG.
