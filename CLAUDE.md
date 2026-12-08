# Forja — contexto para continuar

Preferências do dono e detalhes da máquina dele ficam em `CLAUDE.local.md` (fora do git).

Estúdio open source de agentes de IA (Apache-2.0). Repositório: https://github.com/jdeveloperweb/forja

## Stack

Java 21 (Corretto) · Spring Boot 4.2 · Spring AI 2.1.0 · Jackson 3 (`tools.jackson.*`, anotações ainda em `com.fasterxml.jackson.annotation`) · SQLite · GraalJS 24.2.2 (ferramentas TypeScript) · Studio em JavaScript puro (ES modules, sem build).

```
forja-core      agentes, fluxos, memória, conhecimento, ferramentas, sandbox TypeScript, AgentRunner (o laço)
forja-studio    UI do Studio (resources/META-INF/resources/forja), StudioApi, APIs compatíveis OpenAI e Anthropic
examples/assistant  app de exemplo: 8 agentes (agents/*.yaml), fluxo write-a-post, tools/currency.ts, testes do Crivo
docs/           cover.html/png (capa em PT), cover-en.html/png (capa em EN), screenshots/ (PT) e screenshots/en/, launch-post.md (posts de lançamento)
forja.sh / forja.ps1 / forja.cmd   sobe tudo com Docker Compose (Ollama, modelos, SearXNG, Studio, Caddy p/ HTTPS)
```

## Rodar sem Docker

Precisa de Java 21 e de um Ollama acessível (padrão `http://localhost:11434`; SearXNG opcional para busca na web).

```bash
mvn -q install -DskipTests                       # um módulo só: -pl forja-core,forja-studio
cd examples/assistant
java -jar target/forja-example-assistant-0.1.0-SNAPSHOT.jar --forja.searxng-url=http://localhost:8888   "--spring.web.resources.static-locations=file:<caminho do repo>/forja-studio/src/main/resources/META-INF/resources/"   --spring.web.resources.cache.period=0          # UI servida do código: editar JS/CSS não precisa rebuild
```

Studio: http://localhost:8080/forja/ · Testes: `mvn test -pl forja-core`. O app rodando segura o jar de `examples/assistant`: pare antes de rebuildar esse módulo.
Dados locais (agentes editados, histórico, chaves) ficam em `examples/assistant/data/` (fora do git).

## Convenções do código

- UI: `h(tag, attrs, ...children)` traduz sozinho os filhos string (i18n exato). Texto com variável: `tr(\`...\`)` + um padrão em `PT_PATTERNS` no `js/i18n.js`. Todo texto novo precisa da tradução PT no mapa `PT`.
- `replaceChildren(null)` vira o texto "null": filtrar nulos.
- Nomes de classe CSS colidem fácil (`.station`, `.trace` já existem): prefixar as novas.
- No Git Bash, heredoc engole contrabarra: para regex e `\n` em Java/Python, escrever com o Edit/Write e não por heredoc.
- Conferir JS com `node --check` numa cópia `.mjs`.
- Agentes são YAML (`AgentSpec`): models (chat, router, reasoning, vision, embedding), memory, tools, confirm, mcp, knowledge, team, options (temperature, contextWindow, maxSteps, **mustUse**).

## O que existe (dez/2026)

- **Studio:** Bancada (explica o que é um agente: laço pensa→age→observa, 5 partes, agente × fluxo, como conversar), páginas separadas de Agentes e Fluxos, editor visual de agente, Ferramentas (HTTP sem código, TypeScript, Java), Crivo (testes comparando modelos), Métricas, Memória, Conhecimento, Modelos e chaves, Conectar, Dados, busca Ctrl+K, tema escuro, PT/EN.
- **Playground:** mapa do agente que acende; faixa "Ao vivo" com cada movimento; placar (chamadas, ferramentas, tokens, tempo, custo); laboratório para testar outro modelo sem mudar o agente (`model` no `/forja/api/run` → `modelOverride`); "Perguntar de novo"; atalhos "Levar para produção"; volta para uma execução em andamento sem zerar o cronômetro.
- **Ferramentas TypeScript:** `toolset()` + `tool({name, description, params, run})`; globais `http`, `fetch`, `secret`, `store`, `tools.call`, `ask`, `log`. Sandbox GraalJS (sem IO/threads/Java), contexto novo por chamada, watchdog de tempo. Editor que checa ao digitar, testa com dados reais e escreve com IA. Agentes `coder` (code-runner) e `toolsmith`.
- **APIs:** OpenAI `/forja/v1`, Anthropic `/forja/anthropic/v1/messages` (+ `/models`, stream SSE), ferramenta direta `POST /forja/api/tools/call/{fn}`. Chave = `forja.api-key` ou a senha.
- **mustUse:** se o agente responde sem chamar a ferramenta exigida, o texto é segurado, descartado e ele é chamado de novo (evento `repair`). `runCode` sem código agora devolve erro em vez de "(nothing)".
- **Docker:** `./forja.sh up` (Linux/macOS) / `forja up` (Windows), modo VPS com senha automática, `--domain` com HTTPS, `--gpu`, `status`, `logs`, `pull`, `password`, `update`, `down`.
- **Divulgação:** o projeto é BR: README.md é o principal, em português (capa `docs/cover.png`, capturas em `docs/screenshots/`); README.en.md é a versão em inglês (`docs/cover-en.png`, `docs/screenshots/en/`). Capturas: Playwright com `localStorage forja.lang` = "pt" ou "en".

## Pendências e próximos passos

1. **Docker nunca foi testado de verdade** (build da imagem, `forja.sh up`, `--domain`). Precisa de Docker Desktop aqui ou de uma VPS.
2. **coder com modelo de 7B não é confiável:** com mustUse ele roda o código e admite o erro, mas responde com uma correção que não rodou de novo. Ideias: exigir que o último `runCode` tenha passado antes de aceitar a resposta; testar com qwen2.5:14b numa máquina com GPU ou com modelo pago (com OK e estimativa).
3. (feito) URLs do GitHub já estão no README e no post.
4. Gravar um GIF/vídeo curto do Playground para o post e o README.
5. O `forja.sh` fala só português; o Studio é PT/EN.
6. Ideias levantadas: comparar dois modelos lado a lado no Playground; exportar fluxos como projeto; mais exemplos de ferramentas TypeScript (CNPJ, CEP).
