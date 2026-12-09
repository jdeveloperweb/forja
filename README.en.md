<h3 align="center">AI agents that don't make up results, on small models, on your own server.</h3>

<p align="center">
  <a href="https://github.com/jdeveloperweb/forja/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/jdeveloperweb/forja/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/jdeveloperweb/forja/pkgs/container/forja"><img alt="Image" src="https://github.com/jdeveloperweb/forja/actions/workflows/image.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-f0561d"></a>
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-14171b">
  <img alt="Spring AI" src="https://img.shields.io/badge/Spring%20AI-2.1-2f7d55">
  <img alt="Ollama" src="https://img.shields.io/badge/runs%20on-Ollama-2f5bbf">
</p>

<p align="center">
  <img src="docs/cover-en.png" alt="Forja: forge AI agents that do the work" width="100%">
</p>

<p align="center">
  <b>An open-source studio for AI agents that actually do things.</b><br>
  Build them on screen, watch every step live, run them on free local models or on paid ones with your key,<br>
  and put them in production behind the OpenAI or the Anthropic API, with one command.
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#why-forja">Why Forja</a> ·
  <a href="#what-is-an-ai-agent">What is an agent?</a> ·
  <a href="#what-you-get">Features</a> ·
  <a href="#in-production">Production</a> ·
  <a href="#coming-next">Coming next</a> ·
  <a href="README.md">Português</a>
</p>

---

![Forja em ação](docs/img/demo.gif)

Most "AI agent" demos stop at a chat box. Forja is the workbench around it: you **snap a model, memory, tools, documents and a team together**, you **see each move the agent makes** (what it recalled, which model thought, which tool it called, what came back, what it cost), and when it works you **ship it**: as an API any app already speaks, as a Docker project, or inside your Java code.

It runs **on your own machine for free** (Ollama + open models, even a 7B on a CPU), and switches to **OpenAI, Anthropic, Gemini, Groq or OpenRouter** with your key whenever you want more power, agent by agent. And it doesn't let a small model fake it: an answer only counts once the tool really ran and passed.

```bash
git clone https://github.com/jdeveloperweb/forja.git && cd forja && ./forja.sh up
```

That's it (on Windows: `forja up`). The script pulls the published image `ghcr.io/jdeveloperweb/forja` (amd64 and arm64), brings up Ollama, the models, web search and the Studio, and prints where everything is.

<p align="center"><img src="docs/screenshots/en/workbench.png" alt="The workbench explains what an agent is" width="100%"></p>

## Quick start

You only need Docker (the script installs it on a Linux server if it's missing).

**On your computer**

```bash
./forja.sh up        # Linux and macOS
forja up             # Windows (forja.cmd): starts Docker Desktop and opens the browser
```

The Studio opens at http://localhost:8080, reachable only from your machine, no password.

**On a VPS**

```bash
./forja.sh up                              # open to the network, with a generated password
./forja.sh up --domain agents.example.com  # with HTTPS (point the domain at the server first)
```

On a server, Forja always starts with a password (user `forja`). At the end, `up` prints every address (the script speaks Portuguese for now; the Studio has English and Portuguese):

```
  Forja no ar
  ─────────────────────────────────────────────────────────
  Studio (agentes)   http://203.0.113.10:8080/forja/
  Criar um agente    http://203.0.113.10:8080/forja/#/agent/new
  Playground         http://203.0.113.10:8080/forja/#/play
  Ferramentas        http://203.0.113.10:8080/forja/#/tools
  Modelos e chaves   http://203.0.113.10:8080/forja/#/models
  API OpenAI         http://203.0.113.10:8080/forja/v1
  API Anthropic      http://203.0.113.10:8080/forja/anthropic
  Login              usuário: forja   senha: ••••••••••••
```

The first run downloads about 5 GB of models. After that it starts in seconds.

| Command | What it does |
|---|---|
| `up` | starts everything and prints the addresses (`--gpu`, `--port 9090`, `--domain …`, `--local`, `--public`, `--build`) |
| `status` | addresses, password and what is running |
| `logs` | follows the Studio logs (`logs ollama` for Ollama's) |
| `pull qwen2.5:14b` | downloads one more model; it shows up in Models & keys right away |
| `password` | changes the password |
| `update` | pulls the new image and restarts, keeping agents, tools and conversations |
| `down` | stops everything; nothing is lost |

Needs 8 GB of RAM for a 7B model (16 GB for 14B) and 15 GB of disk. A GPU is optional: `up --gpu` on NVIDIA.

**Image:** by default `up` uses the published image (`ghcr.io/jdeveloperweb/forja:latest`). To pin a version, put `FORJA_IMAGE=ghcr.io/jdeveloperweb/forja:0.2.0` in `.env`. Changed the code? `./forja.sh up --build` builds the image here. Without the script it's plain Docker Compose: `docker compose up -d`.

## Why Forja

There are good agent and AI tools already. Forja is for one case: **reliable agents on small models, running on your own server, tested before they go to production**, and easy to put in a Java backend.

- **Built for small models.** An answer only counts after the required tool passed (`mustUse`); code written without running is run by Forja itself; code proves itself with `{ got, expected }` checks; actions in `confirm` wait for your yes; broken tool calls are repaired. All of it in the loop, not in the prompt.
- **Evals built in.** Crivo runs the same cases on several models, with gates (the tool passed, language, time, a judge), ranks them and gives a 200/422 verdict for CI. Pick the smallest model that does the job, with numbers.
- **YAML in git.** Agents, flows, tools and Crivo cases are files. Export everything as a zip, or one agent as a project with a Dockerfile.
- **Java and Spring.** Embed it in a Spring Boot app; your `@Toolset` classes become tools. No extra Python service to run.
- **Speaks OpenAI and Anthropic.** Any SDK or app calls an agent by changing the base URL.
- **Portuguese first.** Studio and docs in Brazilian Portuguese and English.

| | Forja | Flowise / Langflow | Dify | n8n | CrewAI / LangGraph |
|---|---|---|---|---|---|
| What it is | agent studio and runtime | visual builder for LLM flows | LLM app platform | workflow automation with AI nodes | libraries to write agents in code |
| Built with | Java 21 / Spring AI | TypeScript / Python | Python and TypeScript | TypeScript | Python |
| Agent defined in | YAML (and the Studio) | canvas (exports JSON) | canvas (exports YAML) | canvas (exports JSON) | Python code |
| License | Apache-2.0 | Apache-2.0 / MIT | Apache-2.0 with conditions | Sustainable Use (fair-code) | MIT |

**When to pick another:** for automation with hundreds of ready integrations, n8n (and it can call a Forja agent through the OpenAI API). For building RAG and chatbots on a canvas with a big community, Flowise, Langflow or Dify. For controlling every step of the graph in Python, LangGraph or CrewAI.

## What is an AI agent?

A chat model only writes text. **An agent gets a goal and works on it in a loop**: it thinks about what it needs, uses a tool, reads what came back, and goes around again until it has the answer.

```
you: "How much is 250 dollars in reais?"
  think   → I need today's rate
  act     → convertCurrency(250, "USD")
  look    → { amount: 1423.22, currency: "BRL" }
answer:   "250 dollars are about R$ 1,423.22 today."
```

The model decides each step; Forja runs the tools, keeps the memory and shows you all of it. An agent has five parts, and the Studio lets you snap each one on:

| Part | What it is |
|---|---|
| 🧠 **Brain** | the model: local on Ollama, or paid with your key. A small *router* model can send only the hard questions to a big one |
| 💭 **Memory** | the conversation, plus long-term memories it saves and recalls about each person |
| 🛠 **Hands** | tools: HTTP APIs, your TypeScript, web search, MCP servers, code execution |
| 📚 **Documents** | your PDFs and pages, searched when it needs them (RAG) |
| 👥 **Team** | other agents it can hand part of the work to |

**Agent or flow?** An agent *decides the path* (good when the steps change with every request: support, research, code). A **flow** is a path *you* decide: agents one after the other, several side by side, and a human approving in the middle (good when the process is known and has to come out the same every time).

## What you get

### 🎛 A studio to build agents, not a config file to guess

<p align="center"><img src="docs/screenshots/en/agent-editor.png" alt="The agent editor: snap on a brain, memory, tools and a team" width="100%"></p>
Pick a template, snap on the parts, write the instructions, and it's saved as one readable YAML file:

```yaml
name: coder
description: Writes TypeScript and runs it in a sandbox before answering.
models:
  chat: qwen2.5:7b
tools: [code-runner]
options:
  temperature: 0.1
  mustUse: [runCode]      # it has to run the code before answering
instructions: |
  You are a careful programmer. Write the code, run it with runCode,
  fix it until it works, then answer with the final code.
```

### 🔴 A playground where you watch it work
Every move lights up as it happens, on a map of the agent and on a live reel: *recalled 3 memories → qwen2.5 thinking → used `searchWeb` → read the result → answered*, with the time, tokens and cost of each step. Try the same question on another model in one click (the agent stays as it is), and when you like it, **Take it live** is right there.

<p align="center"><img src="docs/screenshots/en/playground.png" alt="The playground: the agent map and the live reel" width="100%"></p>

### 🛠 Tools with total freedom
- **No code:** point at any HTTP API, map the parameters, test it with real data.
- **In TypeScript:** write any logic in a sandbox (GraalJS): call APIs with `http`/`fetch`, keep state with `store`, read keys with `secret`, call other tools, even ask a model with `ask`. Types and errors are checked as you type.
- **Written by AI:** describe the tool, a model writes the file, you try it and save it. The `toolsmith` agent does this for you in a conversation.
- **Agents created by AI:** ask `agentsmith` for "an agent that…": it settles on one responsibility, picks tools and a model that really exist, checks everything and saves after your "yes". If a tool is missing, it says which one, and `toolsmith` can write it.

<p align="center"><img src="docs/screenshots/en/typescript-tool.png" alt="A TypeScript tool, checked as you type and tried with real data" width="100%"></p>

```ts
toolset({ description: "Money: today's exchange rates" });

tool({
  name: "convertCurrency",
  description: "Converts an amount between currencies at today's rate",
  params: {
    amount: "number: the amount to convert",
    from: "string: ISO code it is in, e.g. USD",
    to: "string?: ISO code to convert to; BRL when left out",
  },
  run({ amount, from, to = "BRL" }) {
    const r = http.get(`https://open.er-api.com/v6/latest/${from}`);
    const rate = r.json<{ rates: Record<string, number> }>().rates[to];
    return { amount: Math.round(amount * rate * 100) / 100, currency: to };
  },
});
```

### 🔀 Flows with a human in the loop
Line agents up: research → write → review → **you approve** → publish. The run waits for your yes (up to 24 h), with the diff of what changed.

### 🧪 Crivo: test before you ship
A set of questions with what a good answer must contain. Run it against several models, compare quality, speed and cost, and pick with numbers instead of vibes.

### 🔌 Speaks the APIs your apps already use

| Endpoint | For |
|---|---|
| `/forja/v1` | anything made for **OpenAI**: SDKs, Open WebUI, n8n, LibreChat, Continue, Flowise… |
| `/forja/anthropic` | anything made for **Anthropic / Claude**: SDKs and apps using the Messages API |
| `/forja/api/tools/call/{name}` | call any tool directly, without an agent |

The agent's name is the model (`flow:<name>` for a flow). Tools, memory and teams keep working behind it.

<p align="center"><img src="docs/screenshots/en/connect.png" alt="Connect: OpenAI format, Anthropic format and tools over HTTP" width="100%"></p>

```python
from openai import OpenAI
client = OpenAI(base_url="http://localhost:8080/forja/v1", api_key="YOUR_PASSWORD")
r = client.chat.completions.create(model="assistant", user="customer-42",
    messages=[{"role": "user", "content": "What do I have to do today?"}])
print(r.choices[0].message.content)
```

```python
import anthropic
client = anthropic.Anthropic(base_url="http://localhost:8080/forja/anthropic", api_key="YOUR_PASSWORD")
m = client.messages.create(model="assistant", max_tokens=1024, metadata={"user_id": "customer-42"},
    messages=[{"role": "user", "content": "What do I have to do today?"}])
print(m.content[0].text)
```

### 🛡 Made for small models that misbehave
Local models are free but sloppy. Forja repairs broken tool calls, asks you before risky actions (`confirm: [sendMessage]`), and with `mustUse` it catches an agent that *says* it ran something without running it, and makes it do it for real.

## Use it every day

- **Personal assistant:** notes, tasks with dates, reminders and messages, remembering how you like things done.
- **Support on your own docs:** drop the PDFs in Knowledge; the agent searches them and answers from what it found.
- **Coding helper:** `coder` writes TypeScript and runs it before answering, so the code you get works.
- **Your own tools in minutes:** "look up a company by tax ID", "check an order in our ERP": ask `toolsmith`, try it with real data, give it to any agent.
- **Content pipeline:** the `write-a-post` flow researches, drafts, reviews and waits for your approval.
- **Inside your automations:** n8n, Zapier or a cron job call an agent through the OpenAI API, or a tool directly over HTTP.

## In production

- **One command on any VPS:** `./forja.sh up --domain agents.example.com` gives you HTTPS (Caddy), a password on the Studio and an API key for clients.
- **Behind your product:** your backend calls `/forja/v1` or `/forja/anthropic` with the official SDKs. Send `user` (OpenAI) or `metadata.user_id` (Anthropic) and each customer keeps their own conversation and memories.
- **Mix free and paid:** keep the everyday agents on local models and give the hard ones a paid model, each with its own key. Every run records its tokens and cost.
- **Take an agent anywhere:** on its page, *Take it anywhere* downloads a standalone project (YAML + Dockerfile + its TypeScript tools).
- **Embed it in Java:** add `forja-studio` to a Spring Boot app and call `AgentRunner`. Your own `@Toolset` classes become tools the agents can use.
- **Keep the data:** everything lives in two Docker volumes (`forja` for agents, tools, keys and history in SQLite; `ollama` for models). `update` keeps both.

## How it's built

Java 21 · Spring Boot 4 · [Spring AI](https://spring.io/projects/spring-ai) 2.1 (agents, tool calling, sessions, MCP) · Ollama · SQLite · GraalJS for TypeScript tools · a dependency-free vanilla JS Studio.

```
forja-core      agents, flows, memory, knowledge, tools, the TypeScript sandbox, the run loop
forja-studio    the Studio UI, its API, and the OpenAI / Anthropic compatible endpoints
examples/       a ready-to-run app with 8 agents, a flow, tools and Crivo test sets
```

**Without Docker** (Java 21 and an Ollama running):

```bash
mvn -q install -DskipTests
cd examples/assistant && java -jar target/forja-example-assistant-*.jar
```

## Coming next

Being built now, for the next release (details in [ROADMAP.md](ROADMAP.md)):

- **Model profiles:** the agent adapts to the model it runs on (context, temperature, how to ask).
- **Task templates when creating an agent:** support, code, research, extraction and automation, with tools, rules and Crivo cases ready.
- **Crivo recommends the model:** the smallest or cheapest one that passes your cases, applied in one click.
- **Model ladder (fallback):** try the local model, move up to the next only when it fails.
- **Time and budget limits per agent.**
- **Structured output with JSON Schema,** checked and asked again when it comes back wrong.
- **Agent versions and publishing:** test the draft, publish when it passes, roll back when needed.
- **Triggers:** schedules and webhooks.
- **Health dashboard per agent** with Prometheus metrics.
- **Share agents:** import from a GitHub URL, and a community gallery.

## Contributing

Issues and pull requests are welcome, in English too. Start with [CONTRIBUTING.md](CONTRIBUTING.md) (running locally, layout, tests, commits; written in Portuguese with an English note) and the [good first issues](docs/good-first-issues.md). A new example agent, a translation of the Studio or Crivo cases for your language are welcome too. Built an agent that works? [Show it](https://github.com/jdeveloperweb/forja/issues/new?template=share-agent.yml).

Want to compare local models? The [40-task benchmark](docs/benchmark/README.md) runs on Crivo.

## License

[Apache-2.0](LICENSE). Use it, change it, sell what you build with it.
