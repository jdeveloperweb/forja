# Como contribuir com a Forja

> **English:** issues and pull requests in English are welcome. The rules below are the same in any language: run the tests, keep PRs small, one subject each, and show how you tested. The project speaks Portuguese first, but nobody will ask you to write in it.

Obrigado por querer ajudar. Este guia mostra como rodar o projeto, onde fica cada coisa e o que a revisão olha.

## Rodar local

Precisa de **Java 21** (Temurin ou Corretto), **Maven 3.9** e um **Ollama** acessível (padrão `http://localhost:11434`) com um modelo que chama ferramentas, como `qwen2.5:7b`. O SearXNG é opcional (só para a busca na web).

```bash
git clone https://github.com/jdeveloperweb/forja.git && cd forja
mvn -q install -DskipTests
cd examples/assistant
java -jar target/forja-example-assistant-0.1.0-SNAPSHOT.jar
```

O Studio abre em http://localhost:8080/forja/.

Para mexer na interface sem rebuildar a cada mudança, sirva o JS/CSS direto do código:

```bash
java -jar target/forja-example-assistant-0.1.0-SNAPSHOT.jar \
  "--spring.web.resources.static-locations=file:$(cd ../.. && pwd)/forja-studio/src/main/resources/META-INF/resources/" \
  --spring.web.resources.cache.period=0
```

Agora é só recarregar o navegador. Algumas dicas:

- O app rodando segura o jar de `examples/assistant`: pare antes de rebuildar esse módulo.
- Os dados locais (agentes editados, histórico, chaves) ficam em `examples/assistant/data/`, fora do git.
- Com Docker: `./forja.sh up --build` constrói a imagem a partir do seu código, em vez de baixar a publicada.

## Onde fica cada coisa

```
forja-core/        o motor: agentes, o laço (AgentRunner), fluxos, memória, conhecimento,
                   ferramentas, sandbox TypeScript (GraalJS), Crivo, provedores de modelo
  run/             AgentRunner, mustUse, código escrito sem rodar, resposta só código
  reliability/     conserto de chamadas de ferramenta, confirmações, ToolGuard
  crivo/           os evals: CrivoSpec (o YAML), CrivoScore (a nota), Crivo (roda e ranqueia)
  spec/            AgentSpec (o YAML do agente), agentsmith, detecção de idioma
  tool/            catálogo, ferramentas embutidas, HTTP sem código, TypeScript (script/)
forja-studio/      o Studio (JS puro em resources/META-INF/resources/forja, sem build)
                   e as APIs: StudioApi, OpenAiCompatApi, AnthropicCompatApi, exportação
examples/assistant o app de exemplo: agents/*.yaml, flows/, tools/ (.ts e .yaml), crivo/
                   e as ferramentas Java do exemplo (notas, tarefas, mensagens)
deploy/            entrypoint da imagem e configuração do SearXNG
docs/              capas, capturas, posts de lançamento, benchmark
```

## Como adicionar

### Um agente

Um agente é um arquivo YAML em `examples/assistant/agents/` (ou na pasta `agents/` do seu app). Veja `coder.yaml` e `assistant.yaml`. Regras que funcionam com modelo pequeno:

- Uma responsabilidade por agente.
- Instruções curtas e concretas: diga qual ferramenta usar e quando.
- Ação que muda algo fora (mandar mensagem, salvar, pagar) vai em `confirm`.
- Se a resposta só vale depois de uma ferramenta (rodar código, consultar um dado), use `options.mustUse`.
- Junto com o agente, mande um `crivo/<agente>.yaml` com 3 a 8 casos. É assim que a gente sabe que ele funciona.

### Uma ferramenta

- **HTTP sem código:** crie no Studio (Ferramentas → HTTP) e copie o `.yaml` gerado para `examples/assistant/tools/`. Exemplo: `tools/weather.yaml`.
- **TypeScript:** um arquivo `tools/<nome>.ts` com `toolset()` e `tool({ name, description, params, run })`. Exemplo: `tools/currency.ts`. Os globais (`http`, `fetch`, `secret`, `store`, `tools.call`, `ask`, `log`) estão em `forja-core/src/main/resources/dev/forja/tool/script/forja.d.ts`. Teste no editor do Studio com dados reais antes de mandar.
- **Java:** uma classe anotada com `@Toolset(name = "...")` e métodos `@Tool` (é um bean do Spring). Exemplo: `examples/assistant/src/main/java/dev/forja/examples/assistant/NotesTools.java`. Ferramenta embutida, para todo app, vai em `forja-core/src/main/java/dev/forja/tool/builtin/` e é registrada no `ForjaAutoConfiguration` (`catalog.register("clock", ...)`).

Uma boa ferramenta devolve um texto curto que o modelo consegue ler, aceita entrada meio errada quando dá (veja `ClockTools.parse`, que entende "next friday" onde se pedia uma data) e explica o erro em vez de estourar uma exceção.

### Um exemplo

Exemplos novos entram em `examples/assistant` (agente, ferramenta, casos do Crivo). Um app de exemplo separado só quando precisa de dependências próprias: novo módulo em `examples/<nome>` e no `<modules>` do `pom.xml` raiz.

### Texto no Studio

O Studio é PT/EN. Todo texto novo na interface precisa da tradução PT no mapa `PT` de `js/i18n.js`. Texto com variável usa `tr(\`...\`)` e um padrão em `PT_PATTERNS`. Para conferir o JS: copie o arquivo para `.mjs` e rode `node --check`.

## Testes

```bash
mvn -B test -pl forja-core,forja-studio -am
```

É o que a CI roda em cada PR. Os testes não precisam de Ollama nem de rede. Para mudanças no comportamento de um agente com modelo de verdade, rode o Crivo dele (`./forja.sh crivo coder`) e cole o resultado no PR.

Código Java: tabs, estilo Spring (veja os arquivos vizinhos), Javadoc curto dizendo o porquê. Sem dependência nova sem conversar antes numa issue.

## Commits

Mensagens em português, no formato que o histórico já usa:

```
feat(core): runCode compara os checks { got, expected } e falha quando um está errado
fix(studio): rótulos de seção com espaço até o bloco de baixo
docs: README em inglês com capturas
i18n: mensagens novas do mustUse em português
```

Tipos: `feat`, `fix`, `docs`, `test`, `refactor`, `i18n`, `ci`, `chore`. Escopo opcional: `core`, `studio`, `run`, `crivo`, `docker`. Diga o que muda para quem usa, não só o que mudou no código. Em inglês também vale.

## Pull requests

1. Para mudança grande, abra uma issue antes: economiza trabalho dos dois lados.
2. Um assunto por PR. Pequeno é revisado mais rápido.
3. Preencha o modelo do PR: o que muda e como testou.
4. A CI precisa passar.

A revisão olha, nesta ordem: se funciona com modelo pequeno (é a promessa do projeto), se tem teste ou caso do Crivo, se o texto para o usuário é claro e traduzido, e se o código segue o estilo dos vizinhos. Pode vir pedido de ajuste; é normal. Quando estiver tudo certo, o mantenedor faz o merge.

Procurando por onde começar? Veja [docs/good-first-issues.md](docs/good-first-issues.md) e o [ROADMAP.md](ROADMAP.md).

## Conduta

Este projeto segue o [Código de Conduta](CODE_OF_CONDUCT.md). Ao participar, você concorda com ele.

## Licença

Ao contribuir, você concorda que a sua contribuição é licenciada sob a [Apache-2.0](LICENSE), a mesma do projeto.
