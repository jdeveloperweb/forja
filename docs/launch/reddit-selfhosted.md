# Reddit r/selfhosted

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: o sub quer saber como instala, quanto de recurso usa, onde ficam os dados e se liga para fora. A imagem publicada (amd64 e arm64) precisa estar no ar e testada numa VPS limpa antes. Leia as regras do dia (alguns dias têm restrição para posts de projeto próprio). Uma captura de tela do Studio no post.

---

**Title:**

```
Forja: self-hosted AI agent studio. One command brings up Ollama, models, web search and the UI, with HTTPS
```

**Text:**

I built Forja, an open-source (Apache-2.0) studio for AI agents that runs on your own server with local models. Agents that can call your APIs, run code in a sandbox, search the web and answer behind an OpenAI-compatible endpoint, without sending anything to a third party.

**Install**

```bash
git clone https://github.com/jdeveloperweb/forja.git && cd forja
./forja.sh up                                  # local: 127.0.0.1, no password
./forja.sh up --domain agents.example.com      # VPS: HTTPS with Caddy + generated password
```

It's Docker Compose underneath: `ghcr.io/jdeveloperweb/forja` (amd64 and arm64), `ollama/ollama`, `searxng/searxng` and, with `--domain`, `caddy:2`. On a headless Linux box it opens on the network with a generated password by default. `--gpu` uses an NVIDIA card. Prefer plain compose? `docker compose up -d` works too; the script just fills `.env` and waits for the models.

**Resources:** 8 GB RAM for a 7B model (16 GB for 14B), ~15 GB disk. First start downloads ~5 GB of models. Works CPU-only; a GPU just makes it faster.

**Data:** two volumes: `forja` (agents, tools, keys and history in SQLite) and `ollama` (models). `./forja.sh update` pulls the new image and keeps both. `./forja.sh export` gives you a zip of agents, flows, tools and tests (no keys, no history).

**Outbound traffic:** models run in Ollama on your box. Web search goes through your own SearXNG. Paid providers (OpenAI, Anthropic, Gemini, Groq, OpenRouter) are only called if you add a key and choose them for an agent.

**What you do with it**

- Agents as YAML files (keep them in git), built in a web UI where you watch every step live.
- Tools: any HTTP API without code, TypeScript in a sandbox, or your Java code.
- Small-model guard rails: the agent can't claim it ran something it didn't (`mustUse`), and actions like sending a message wait for your approval.
- Built-in tests (Crivo) to compare models on your own cases before switching.
- OpenAI and Anthropic compatible endpoints: plug it into Open WebUI, n8n, LibreChat or anything that takes a base URL. The agent's name is the model.

Repo: https://github.com/jdeveloperweb/forja

Feedback on the install path is the most useful thing right now: what broke, what you had to work out yourself.
