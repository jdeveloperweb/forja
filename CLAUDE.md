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

- **Studio:** Bancada (explica o que é um agente: laço pensa→age→observa, 5 partes, agente × fluxo, como conversar), páginas separadas de Agentes e Fluxos, editor visual de agente, Ferramentas (HTTP sem código, TypeScript, Java), Crivo (testes comparando modelos), Métricas, Memória, Conhecimento, Modelos e chaves, Integrações, Dados, busca Ctrl+K, tema escuro, PT/EN.
- **Playground:** mapa do agente que acende; faixa "Ao vivo" com cada movimento; placar (chamadas, ferramentas, tokens, tempo, custo); laboratório para testar outro modelo sem mudar o agente (`model` no `/forja/api/run` → `modelOverride`); "Perguntar de novo"; atalhos "Levar para produção"; volta para uma execução em andamento sem zerar o cronômetro.
- **Ferramentas TypeScript:** `toolset()` + `tool({name, description, params, run})`; globais `http`, `fetch`, `secret`, `store`, `tools.call`, `ask`, `log`. Sandbox GraalJS (sem IO/threads/Java), contexto novo por chamada, watchdog de tempo. Editor que checa ao digitar, testa com dados reais e escreve com IA. Agentes `coder` (code-runner) e `toolsmith`.
- **APIs:** OpenAI `/forja/v1`, Anthropic `/forja/anthropic/v1/messages` (+ `/models`, stream SSE), ferramenta direta `POST /forja/api/tools/call/{fn}`, HTTP simples `POST /forja/api/agents/{a}/ask` (sem `session` cada chamada é independente). Chave = `forja.api-key` ou a senha. `StudioGuard.forClients`: as rotas de cliente (`/agents/*/ask`, `/tools/call/*`, `/confirmations*`) aceitam `Authorization: Bearer` ou `x-api-key`; a api-key nunca abre o Studio.
- **Integrações** (`#/integrations`, `js/views/integrate.js`, substituiu Conectar): endereço/chave/agente com os valores reais (`overview.access` diz se há senha/api-key/public-url, nunca os valores), abas HTTP simples/OpenAI/Anthropic/ferramenta com trechos prontos, caixa de teste, "bom saber" (sessão, tempo, aprovações, erros), checklist de produção e tabela de endereços.
- **Exportar/importar** (`Bundle.java`): `GET /forja/api/bundle.zip` (agentes, fluxos, ferramentas .yaml/.ts, crivo; sem chaves/histórico) e `POST /forja/api/bundle?apply=false|true` (zip no corpo): valida cada arquivo, mostra novo/substitui/igual e aplica tudo ou nada. Na página Dados e em `./forja.sh export|import` / `forja export|import`.
- **mustUse:** a resposta só vale depois que a **última** chamada da ferramenta exigida passou (`AgentRunner.passed`: lê a última linha de veredito — "Returned:", "Loads." passam; "Error", "Failed", "Does not load", "Returned: (nothing" falham; "Cannot run:" = linguagem que o sandbox não roda, pode responder dizendo isso). Enquanto não passa, o texto fica segurado; o agente é chamado de novo com o erro real (evento `repair`), até 3 tentativas; depois disso a execução falha. O resultado da ferramenta chega como string JSON: `unquote` antes de ler.
- **Resposta só código:** `options.answer: code` (coder usa): o texto fica segurado até o fim e sai só o bloco de código (`CodeAnswer.of`), sem as palavras em volta e sem o `return [{ case, got, expected }]` final. Sem bloco de código, a resposta fica como veio. Campo "Resposta" no editor do agente.
- **Código escrito sem rodar:** quando o agente deve um `mustUse` cuja ferramenta recebe `code` (runCode) e responde com código em texto, a Forja roda esse código ela mesma (`runWrittenCode`, evento `repair` kind `auto-run` + `tool.started/completed` no trace); se passa, a resposta vale; se falha, o erro volta para ele corrigir. Coder no 7B: de 3 recusas (7 min) para aceito em 82 s.
- **agentsmith (agente que cria agentes):** toolset `agentsmith` (`dev.forja.spec.AgentSmith`, registrado no `ForjaAutoConfiguration`): `agentGuide`, `listModels`, `listToolsets`, `listAgents`, `readAgent`, `checkAgent`, `saveAgent(yaml, replace)`. O `checkAgent` confere o rascunho contra o que existe de fato (modelo instalado e com tools, toolsets, funções em `confirm`/`mustUse`, time, bases) e avisa função que altera algo fora do `confirm`; `saveAgent` recusa com problema, não sobrescreve sem `replace` e não deixa o agentsmith se reescrever. Agente `agentsmith.yaml`: uma responsabilidade por agente, `confirm: [saveAgent]`, `mustUse: [checkAgent]`.
- **Idioma:** com `language: auto`, `Languages.detect` lê o idioma da mensagem e a regra do prompt nomeia o idioma ("The user writes in Brazilian Portuguese…"): o 7B ignora "responda no idioma do usuário" quando as instruções são em inglês.
- **Respostas em Markdown:** `js/md.js` (só nós DOM, nunca innerHTML) desenha código com cores e botão copiar, também durante o streaming.
- **Checks no runCode:** o código devolve `[{ case, got, expected }]`; `Checks` compara (1 e 1.0 iguais, objetos sem ordem) e acrescenta "Wrong: …" + "Failed: N of M checks wrong" → falha no mustUse. `tool.completed` leva `ok` (lido do resultado inteiro).
- **Evals (Crivo):** `crivo/<agente>.yaml` com `judgeModel`, `minScore` e, por caso, `tools`, `notTools`, `args`, `answer` e as barreiras `toolsPass`, `language`, `maxSeconds`, `judge` (modelo lê a resposta com a rubrica). Barreira falhou = caso reprovado, nota limitada a 60. "Virar teste" no Playground → `POST /forja/api/crivo/{agente}/cases`. Veredito síncrono para CI: `POST /forja/api/crivo/{agente}/check` (200 aprovado, 422 reprovado) e `./forja.sh crivo <agente> [modelos]` / `forja crivo` no Windows. O evento `repair` leva `dropped` (o texto descartado), visível no raio-x.
- **Docker:** `./forja.sh up` (Linux/macOS) / `forja up` (Windows), modo VPS com senha automática, `--domain` com HTTPS, `--gpu`, `status`, `logs`, `pull`, `password`, `update`, `down`.
- **Perfis por modelo** (`ModelProfiles`, kv ns `model-profile`): janela de contexto, temperatura (vale quando o agente está no padrão 0.2), keepAlive e notas, por modelo; o `OllamaModels.chat` aplica. Botão "Ajustar" em Modelos. `GET/PUT /forja/api/model-profiles[/{model}]`.
- **Escada de modelos:** `models.fallback: [..]`. Se o cérebro falha, estoura o tempo ou esgota as 3 tentativas de mustUse/schema, sobe para o próximo (evento `model.escalated` {from, to, reason}). Sem escada quando o Playground força um modelo (`modelOverride`).
- **Limites:** `options.timeoutSeconds` (para a execução e dá erro claro) e `options.monthlyBudgetUsd` (soma de `forja_spend` no mês, só modelos pagos; recusa antes de chamar). `GET /forja/api/agents/{a}/spend`.
- **Saída estruturada:** `options.output` = JSON Schema (subconjunto: type, enum, required, properties, additionalProperties:false, items, min/max, min/maxLength). `JsonAnswer` acha o JSON na resposta, confere e pede de novo (evento `repair` kind `schema`); a saída vira o JSON formatado e o `/ask` devolve `data` já lido.
- **Versões e publicação** (`AgentVersions`, tabela `forja_agent_versions`): todo `AgentSpecStore.save` grava uma versão (importar zip não grava: só no próximo save). Studio ("studio") e Crivo ("crivo") usam o rascunho; qualquer outra origem (API, OpenAI/Anthropic, gatilhos) usa a publicada, se houver. Aba Versões no editor: diff, publicar (avisa sem Crivo ou abaixo de 80%), restaurar (vira versão nova). Selo "vN no ar" nos cartões (`GET /forja/api/agents-published`).
- **Recomendação do Crivo:** `Crivo.recommend` = o menor modelo (por tamanho; pagos por último) com ≥80% dos casos aprovados. Cartão no editor ("Usar") e selo nos cartões (`/forja/api/crivo/recommendations`).
- **Gatilhos** (`dev.forja.trigger.Triggers`, YAML em `forja.triggers-dir`, padrão `triggers/`): agenda cron de 6 campos (Spring, com segundos) ou webhook `POST /forja/hooks/{nome}` com token (`?token=` ou `X-Forja-Token`; errado = 404). Texto com `{{body}} {{date}} {{now}}`; origem `trigger:<nome>`. Página `#/triggers`. No modo demo o token não sai na API.
- **Saúde por agente** (`Health`): falhas, p50/p95, reparos, erros de ferramenta, gasto, origens e veredito, em Métricas; `GET /forja/api/health/agents?days=` e `/forja/api/metrics/prometheus` (aceita a api-key).
- **Compartilhar:** `POST /forja/api/bundle/from-url?apply=` (`UrlImport`: repositório/pasta do GitHub via codeload, blob, .zip, .yaml/.ts solto; só https, recusa IP privado, 30 MB). `./forja.sh add <link> [--yes]` / `forja add`. Galeria `gallery/index.json` (+ cópia em `META-INF/resources/forja/gallery.json` para quando o GitHub não responde) com `gallery/erp-support`, `invoice-extractor` e `email-triage`, cada um com casos do Crivo. Página Dados.
- **Modo demo** (`forja.demo=true`, `DemoGuard`): só leitura (GET + preview/parse), faixa no topo do Studio.
- **Kit de lançamento:** CI e imagem GHCR em `.github/workflows`, `CONTRIBUTING.md`, `ROADMAP.md`, `docs/good-first-issues.md` (rascunhos, não criados), `docs/launch/` (rascunhos de posts, nada publicado), `docs/benchmark/` (40 casos, sem números ainda).
- **Pacote de 11/12/2026 (10 recursos, feitos em paralelo e juntados):**
  - **Fases e previsão** (`js/phase.js`, `run/Eta`, `PlayApi`): fase atual da execução a partir dos eventos; `GET /forja/api/agents/{a}/eta?model=` (p50/p90 das últimas 20 bem-sucedidas, `loaded` do `/api/ps`).
  - **Comparar modelos** (`js/views/compare.js`): 2–3 modelos em sequência pelo `/run` com `model`, sem sessão; colunas viram abas no celular.
  - **Refazer do passo** (`run/Replay`, `ReplayHistory`, `ReplayApi`, `js/views/replay.js`, tabela `forja_replays`): `GET/POST /forja/api/runs/{id}/replay`, `/replay/compare`. O trace agora grava o texto do modelo, resultado completo da ferramenta e a mensagem de cada nova tentativa; execuções antigas não podem ser refeitas.
  - **Primeiro sucesso** (`GET/PUT /forja/api/onboarding`, kv ns `studio`), **avisos com conserto** (`run/Advice`, `GET /forja/api/advice`, ações `POST /agents/{a}/model|budget`, `/triggers/{n}/enabled`, `/models/pull`, `/crivo/{a}/cases/from-runs`) e **sugestões do Crivo** (`crivo/CaseSuggestions`, `BenchApi`, `GET /forja/api/crivo/{a}/suggestions`, `accept|dismiss`; recusas gravadas em kv `confirm-declined`).
  - **Starters** `forja-spring-boot-starter` e `forja-studio-spring-boot-starter`, fachada `dev.forja.Agents`, `examples/minimal`, profile `release` + `.github/workflows/release.yml` (tag `v*`). Namespace `dev.forja` ainda não verificado no Central.
  - **Telegram** (`trigger/TelegramBots`, `TelegramClient`, `TelegramApi`): long polling ou webhook (`/forja/hooks/telegram/{nome}`), token no cofre (`telegram.<gatilho>`), `allow`, sessão `tg-<chatId>`, botões de aprovação.
  - **OpenTelemetry** (`telemetry/*`): desligado por padrão; `forja.telemetry.otlp-endpoint` ou `OTEL_*`; conteúdo só com `capture-content`; `deploy/otel/`.
  - **Usuários e papéis** (`UsersApi`, `AccessRules`, `StudioGuard` reescrito, tabelas `forja_users`, `forja_user_sessions`, `forja_audit`, `forja_decisions`): sem usuários = aberto como antes; a senha única continua como chave mestra de admin. **Toda rota de escrita nova que não for "editor" precisa entrar em `AccessRules.RULES`; todo `fetch` direto no Studio precisa do cabeçalho `X-Forja-Studio: 1`** (o `api.js` já manda).
  - Na junção, os blocos `@media` do fim do `forja.css` de cada frente perderam a `}` final (o git tratou como linha comum): ao juntar blocos que terminam em `}`, conferir o balanço de chaves.
- **Divulgação:** o projeto é BR: README.md é o principal, em português (capa `docs/cover.png`, capturas em `docs/screenshots/`); README.en.md é a versão em inglês (`docs/cover-en.png`, `docs/screenshots/en/`). Capturas: Playwright com `localStorage forja.lang` = "pt" ou "en".

## Pendências e próximos passos

1. **Docker nunca foi testado de verdade** (build da imagem, `forja.sh up`, `--domain`). Precisa de Docker Desktop aqui ou de uma VPS.
2. **coder com 7B:** só responde depois de um `runCode` que passou, com checks `{ got, expected }` certos, e em PT. Na CPU do trab cada tentativa leva 2–3 min e o 7B erra sintaxe e lógica de CPF com frequência: a regra recusa, mas pode acabar em "não aceita" depois de 3 tentativas (~9 min). Precisa de modelo melhor (GPU ou pago, com OK e estimativa). Testes no trab disputam a fila do Ollama com o dono: cancelar os próprios testes (`POST /forja/api/runs/{id}/cancel`) ao terminar.
3. (feito) URLs do GitHub já estão no README e no post.
4. Gravar um GIF/vídeo curto do Playground para o post e o README.
5. O `forja.sh` fala só português; o Studio é PT/EN.
6. Pendências do pacote de dez/2026: tornar público o pacote no ghcr após a 1ª publicação; criar os rótulos `ideia` e `agente-da-comunidade`; e-mail de contato no código de conduta; rodar o benchmark e preencher `docs/benchmark/post-template.md`; GIF `docs/img/demo.gif` (o README já aponta para ele); escada reaproveita a sessão (histórico com as tentativas que falharam); redirecionamento do `UrlImport` não é rechecado contra IP privado; o zip exportado não leva os gatilhos.
7. Ideias levantadas: exportar fluxos como projeto; mais exemplos de ferramentas TypeScript (CNPJ, CEP).
8. Pacote de 11/12: nada foi testado com modelo de verdade (sem Ollama no dia); falta o 1º uso real de fases/comparar/refazer no trab. Maven Central: verificar namespace e cadastrar `CENTRAL_TOKEN_*`/`GPG_*`. Telegram: sem retry de 429, botões pendentes somem ao reiniciar. Usuários: `forja.ps1` sem `user`, CSRF só por SameSite=Strict, bloqueio de login só em memória.
