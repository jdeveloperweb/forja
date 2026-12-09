# Reddit r/LocalLLaMA

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: o sub gosta de números, hardware e honestidade sobre limites. Poste com o GIF ou um vídeo curto do Playground (upload nativo, não link). Flair: "Resources" ou "Other". Responda tudo nas primeiras horas. Se o benchmark de [docs/benchmark](../benchmark/README.md) já tiver rodado, ele vira o post principal e o projeto vai como contexto.

---

**Title:**

```
My 7B agents kept saying "I ran it, tests pass" without running anything. I built an open-source agent studio that holds the answer until the tool actually passed.
```

Alternativa mais curta:

```
Open-source agent studio for Ollama that catches small models faking tool use (runs on CPU)
```

**Text:**

I run agents on qwen2.5:7b on a CPU-only box. Tool calling mostly works. What doesn't: the model *reporting* on its work. It says it ran the code when it didn't, or it gets an error back and answers as if it passed.

So I built Forja (Apache-2.0) around that. Things that made the biggest difference with small models:

1. **`mustUse: [runCode]`**: the reply is held until the *last* call of that tool passed. If not, the agent gets the real error and goes again, up to 3 tries; then the run fails honestly.
2. **Running the code it wrote anyway**: if the model pastes code in its reply instead of calling the runner, Forja runs that code itself. On one CPU run this took the coder agent from 3 refusals in 7 minutes to an accepted answer in 82 s.
3. **Checks instead of "it ran"**: the code returns `[{ case, got, expected }]`; one wrong check fails the run. The model can't hand over code that runs but is wrong.
4. **Naming the language**: "answer in the user's language" gets ignored by a 7B when the instructions are in English. Detecting the language and writing "The user writes in Brazilian Portuguese" in the prompt works.
5. **Repairing broken tool calls** and stopping loops (same call with the same arguments again and again).
6. **Human approval** for anything in `confirm`: the tool isn't run, the model is told it's pending.

And to choose models with numbers: **Crivo**, a built-in eval. You write cases in YAML (which tools, argument regexes, answer regexes, gates for "the tool really passed", language, time, an LLM judge), pick several Ollama models and it ranks them on your cases: score, cases passed, avg time, time to first token, tok/s and how many repairs each model needed.

Everything else: a web studio with a live trace of every step, TypeScript tools in a sandbox, flows with approvals, OpenAI- and Anthropic-compatible endpoints (point Open WebUI or any SDK at it and use the agent name as the model), one command with Docker (`./forja.sh up` pulls Ollama, the models, SearXNG and the studio; `--gpu` for NVIDIA). 8 GB RAM is enough for a 7B.

Limits, honestly: on CPU a coding task can take minutes per try, and the 7B still gets logic wrong often. The point is you get "not accepted, here's the error" instead of a confident fake.

Repo: https://github.com/jdeveloperweb/forja

I'm putting together a benchmark of local models on 40 agent tasks with this ({{LINK_DO_BENCHMARK_SE_JÁ_EXISTIR}}). Which models would you want in it? And what's the trick that made small models reliable for you?
