# Launch posts

Ready to paste. Attach `docs/cover.png` (Portuguese, for LinkedIn) or `docs/cover-en.png` (English, for X, HN and Reddit), plus a short screen recording of the Playground if you have one.

---

## LinkedIn (pt-BR)

**Abri o código da Forja: um estúdio para montar agentes de IA que fazem o trabalho, e não só conversam.**

Todo mundo fala de "agente de IA", mas quase sempre é uma caixa de chat com um prompt grande. Um agente de verdade recebe um objetivo e trabalha num laço: pensa no que precisa, usa uma ferramenta, lê o resultado e repete até ter a resposta.

A Forja é a bancada para isso:

🧠 Você encaixa as partes na tela: modelo, memória, ferramentas, documentos e equipe.
🔴 No Playground, vê cada movimento ao vivo: o que ele lembrou, qual modelo pensou, qual ferramenta chamou, o que voltou, quanto tempo e quanto custou.
🛠 Ferramentas sem código (qualquer API HTTP) ou em TypeScript, com liberdade total. Ou peça para um agente escrever a ferramenta para você.
🔀 Fluxos com uma pessoa no meio: pesquisa → texto → revisão → você aprova.
💸 Roda de graça na sua máquina com Ollama, e usa OpenAI, Anthropic, Gemini ou Groq com a sua chave só onde precisa.
🔌 Fala a API da OpenAI e a da Anthropic: qualquer app, SDK ou automação (n8n, Open WebUI…) conversa com os seus agentes mudando só o endereço.

E sobe com um comando, no seu computador ou numa VPS, já com HTTPS e senha:

`./forja.sh up --domain agentes.seusite.com`

Uma coisa que aprendi construindo: modelo pequeno mente que usou ferramenta. Pedi para um agente escrever e testar uma função de CPF; ele respondeu "rodei e deu certo" sem ter rodado nada. Agora a Forja percebe e manda ele rodar de verdade (`mustUse`). É esse tipo de detalhe que separa demo de produção.

É open source (Apache-2.0), feito em Java 21 com Spring AI. Pode usar, modificar e vender o que construir com ela. Se você monta automações, atende clientes ou só quer um assistente que roda no seu computador, dá uma olhada e me conta o que faltou:

👉 https://github.com/jdeveloperweb/forja

#IA #AgentesDeIA #OpenSource #LLM #Ollama #Java #SpringAI

---

## X / Twitter thread (English)

**1/**
I open-sourced Forja: a studio to build AI agents that do the work, not just chat.

Snap together a model, memory, tools and a team. Watch every step live. Run it free on Ollama or on GPT/Claude with your key. Ship it behind the OpenAI or Anthropic API.

https://github.com/jdeveloperweb/forja

**2/**
An agent is a loop: think → act → look → repeat until it knows.

The Playground shows each move the moment it happens: memories recalled, which model thought, which tool ran with what arguments, what came back, time, tokens, cost.

**3/**
Tools with total freedom:
• any HTTP API, no code
• TypeScript in a sandbox: fetch, store, secrets, call other tools, even ask a model
• or let the toolsmith agent write the tool, try it with real data, and save it

**4/**
It speaks the APIs your stuff already uses.

Point the OpenAI SDK at /forja/v1 or the Anthropic SDK at /forja/anthropic, use the agent's name as the model. n8n, Open WebUI, LibreChat just work.

**5/**
Small local models lie about tools. Mine said "I ran the tests, they pass" without running anything.

Forja now catches that (`mustUse: [runCode]`) and makes the agent actually run it. Plus tool-call repair and human confirmation before risky actions.

**6/**
One command, laptop or VPS, HTTPS included:

./forja.sh up --domain agents.example.com

Java 21 · Spring AI · SQLite · Apache-2.0. Stars, issues and PRs welcome 🔥

---

## Show HN

**Title:** Show HN: Forja – an open-source studio to build, watch and ship AI agents

**Text:**
Forja is a self-hosted workbench for AI agents. You assemble an agent on screen (model, memory, tools, documents, teammates), talk to it in a playground that shows every step of its loop live (tool calls with arguments and results, model timing, tokens, cost), and then expose it through OpenAI- and Anthropic-compatible endpoints, so existing SDKs and apps can use it by changing the base URL.

It runs on local models through Ollama by default and can use paid providers per agent. Tools can be plain HTTP calls configured without code, or TypeScript running in a GraalJS sandbox with http, a key vault, a small KV store and the ability to call other tools or a model. There are flows with a human approval step, and a test runner (Crivo) to compare models on your own questions.

Something I didn't expect: 7B models regularly claim they used a tool when they didn't. Forja has a `mustUse` option that detects an answer given without the required tool call, drops it and asks again.

Stack: Java 21, Spring Boot 4, Spring AI 2.1, SQLite, a vanilla JS UI. `./forja.sh up` brings up Ollama, models, SearXNG and the studio with Docker Compose. Apache-2.0.

I'd love feedback on what you'd need to put something like this in production.

---

## Reddit r/LocalLLaMA

**Title:** I built an open-source agent studio that runs on Ollama and shows every tool call live (and catches 7B models pretending they used a tool)

**Text:** same as Show HN, opening with the `mustUse` story and a GIF of the Playground reel.
