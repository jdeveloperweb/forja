# Rascunhos de "good first issues"

Rascunhos prontos para virar issues no GitHub (rótulo `good first issue`). Cada um é pequeno, tem lugar certo no código e um critério de pronto. Foram tirados lendo o código em dez/2026: confira se ainda vale antes de publicar.

Formato: título, contexto, onde mexer, critério de aceite.

---

## 1. `ClockTools` entende datas em português e espanhol

**Contexto.** `ClockTools.parse` transforma "tomorrow", "next friday", "in 3 days" numa data. Os modelos pequenos muitas vezes passam o texto do usuário do jeito que veio, e no Brasil isso é "amanhã", "próxima sexta", "daqui a 3 dias". Hoje esses casos voltam `null` e a tarefa fica sem data.

**Onde.** `forja-core/src/main/java/dev/forja/tool/builtin/ClockTools.java` (método estático `parse`). Ele também é usado por `TasksTools.addTask` no exemplo.

**Aceite.**
- Entende, pelo menos: `hoje`, `amanhã`/`amanha`, `ontem`, `depois de amanhã`, `daqui a N dias`, `em N dias`, `daqui a N semanas`, `(próxima|proxima|esta) segunda…domingo`, `segunda-feira`; e os equivalentes em espanhol (`mañana`, `pasado mañana`, `en N días`, `el próximo viernes`).
- Acentos opcionais.
- Novo `ClockToolsTest` em `forja-core/src/test/java/dev/forja/tool/builtin/` com data fixa (`LocalDate.of(...)`), cobrindo inglês, português e espanhol.
- A descrição do parâmetro em `resolveDate` deixa de dizer "in English".

---

## 2. `Languages.detect` reconhece francês

**Contexto.** O Crivo já aceita `language: fr` (`CrivoScore.family` tem a família `fr`), mas `Languages.detect` só conhece português, espanhol e inglês. Um caso com `language: fr` sempre reprova, e um agente com `language: auto` não sabe dizer ao modelo que o usuário escreve em francês.

**Onde.** `forja-core/src/main/java/dev/forja/spec/Languages.java` (mapa `WORDS`) e `forja-core/src/test/java/dev/forja/spec/LanguagesTest.java`.

**Aceite.**
- Entrada `"French"` no mapa com ~50 palavras comuns, mais um bônus para letras típicas do francês (`œ`, `è`, `ê`), testando os empates com o português (`ç` e `à` existem nos dois).
- Testes: três frases em francês detectadas como `French`; as frases em português e espanhol que já passam continuam passando.

---

## 3. Testes para `HttpTool.pick` e `HttpTool.schema`

**Contexto.** As ferramentas HTTP sem código dependem de `pick` (pega um pedaço do JSON da resposta, como `current` ou `results.0.name`) e de `schema` (gera o JSON Schema dos parâmetros). Nenhum dos dois tem teste.

**Onde.** `forja-core/src/main/java/dev/forja/tool/http/HttpTool.java` (os dois são `static` e visíveis no pacote). Teste novo em `forja-core/src/test/java/dev/forja/tool/http/HttpToolTest.java`.

**Aceite.**
- `pick`: caminho vazio devolve tudo; caminho com objeto, com índice de lista, caminho que não existe (devolve o texto inteiro), resposta que não é JSON (devolve o texto inteiro), valor simples (string sem aspas).
- `schema`: tipos em minúsculas, `required` só com os obrigatórios, descrição omitida quando vazia.

---

## 4. Ferramenta HTTP: parâmetro opcional ausente não deixa `chave=` vazia na URL

**Contexto.** Numa URL como `https://api.exemplo.com/busca?q={{q}}&pagina={{pagina}}`, se o modelo não manda `pagina` (opcional), `HttpTool.fill` troca por vazio e a chamada sai com `&pagina=`. Várias APIs recusam isso com 400.

**Onde.** `forja-core/src/main/java/dev/forja/tool/http/HttpTool.java`, método `trial` (montagem da URL) e `fill`.

**Aceite.**
- Quando o placeholder é o valor inteiro de um parâmetro da query e o valor não veio, o par `chave=` sai da URL (cuidando do `?` e do `&`).
- Placeholder no caminho (`/users/{{id}}`) continua como está.
- Teste cobrindo: só o primeiro ausente, só o último ausente, todos ausentes, nenhum ausente.

---

## 5. Busca na web: SearXNG fora do ar vira mensagem legível

**Contexto.** Se o SearXNG não responde, `WebSearchTools.webSearch` deixa a exceção do `RestClient` subir. O agente recebe um erro genérico e o modelo pequeno costuma inventar a resposta. Também o número de resultados (5) e o tamanho do trecho (300) estão fixos.

**Onde.** `forja-core/src/main/java/dev/forja/tool/builtin/WebSearchTools.java`; propriedades em `forja-core/src/main/java/dev/forja/config/ForjaProperties.java`.

**Aceite.**
- Falha de conexão ou HTTP de erro devolve um texto como `Web search is unavailable right now (…). Tell the user you could not search.`, sem exceção.
- `forja.search-results` (padrão 5) controla quantos resultados voltam.
- Teste com um servidor HTTP local fake (ou `MockRestServiceServer`) para o caso de sucesso e o de falha.

---

## 6. Casos do Crivo do `coder`: tirar o duplicado e cobrir o que importa

**Contexto.** `examples/assistant/crivo/coder.yaml` tem dois casos iguais ("encurtador de url em python", o segundo com sufixo `-2`), criados pelo botão "Virar teste". Faltam casos que provem o que o `coder` promete.

**Onde.** `examples/assistant/crivo/coder.yaml`. Referência do formato: `forja-core/src/main/java/dev/forja/crivo/CrivoSpec.java`.

**Aceite.**
- Um caso só para o pedido em Python (o sandbox não roda Python: a resposta deve dizer que não rodou).
- Casos novos: validar CPF em TypeScript (`tools: [runCode]`, `toolsPass: true`, `language: pt-BR`), uma função em inglês (`language: en`), e um pedido que não é de código (`notTools: ["*"]`).
- Pelo menos um caso com `judge` em palavras simples.
- `./forja.sh crivo coder qwen2.5:7b` roda sem erro de leitura do arquivo (cole o resultado no PR).

---

## 7. Crivo: baixar o placar em Markdown e CSV

**Contexto.** Quem compara modelos quer colar o resultado num post, numa issue ou numa planilha. Hoje o placar só aparece na tela e no JSON de `GET /forja/api/crivo/{agente}`.

**Onde.** `forja-studio/src/main/java/dev/forja/studio/StudioApi.java` (seção `// ---- crivo ----`), dados de `Crivo.leaderboard`. Botão na página do Crivo em `forja-studio/src/main/resources/META-INF/resources/forja/js/views/pages.js` (`crivoView`).

**Aceite.**
- `GET /forja/api/crivo/{agente}/leaderboard.md` devolve uma tabela Markdown: modelo, nota, casos aprovados, tempo médio, primeiro token, consertos.
- `GET /forja/api/crivo/{agente}/leaderboard.csv` com as mesmas colunas.
- Botão "Copiar como Markdown" no placar (texto traduzido no `js/i18n.js`).

---

## 8. `forja.ps1` aceita `--public`, `--local` e `--domain` como o `forja.sh`

**Contexto.** No Linux/macOS, `./forja.sh up` tem `--public`, `--local` e `--domain` (HTTPS com Caddy). O `forja.ps1` (Windows) só tem `--gpu`, `--port` e `--build`, e o `Invoke-Compose` não liga o perfil `https`.

**Onde.** `forja.ps1`: `Start-Forja` e `Invoke-Compose`. Copie a lógica de `cmd_up` e `compose()` do `forja.sh`.

**Aceite.**
- `forja up --public` abre em `0.0.0.0` com senha gerada; `--local` volta para `127.0.0.1`; `--domain x` grava `FORJA_DOMAIN`, `FORJA_PUBLIC_URL` e liga o perfil `https`.
- Texto de ajuda (o cabeçalho do arquivo) atualizado.
- Testado num Windows com Docker Desktop (descreva no PR).

---

## 9. Imagem multi-arquitetura mais rápida: compilar na plataforma do runner

**Contexto.** A imagem é publicada para `linux/amd64` e `linux/arm64`. O estágio de build do `Dockerfile` roda o Maven dentro da plataforma de destino, então o arm64 compila emulado (QEMU) e demora muito. O jar é o mesmo nas duas arquiteturas.

**Onde.** `Dockerfile` (primeiro estágio) e `.github/workflows/image.yml`.

**Aceite.**
- `FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build`; o estágio final continua por arquitetura.
- O workflow `Image` termina mais rápido (cole os tempos antes e depois).
- `docker run --platform linux/arm64 ghcr.io/jdeveloperweb/forja:<tag>` sobe e o healthcheck fica `healthy`.

---

## 10. Ferramentas TypeScript de exemplo: CNPJ e CEP

**Contexto.** "Consultar empresa pelo CNPJ" e "endereço pelo CEP" são os pedidos mais comuns no Brasil, e as duas APIs públicas da BrasilAPI não pedem chave. Bons exemplos para quem vai escrever a primeira ferramenta.

**Onde.** Arquivos novos `examples/assistant/tools/cnpj.ts` e `examples/assistant/tools/cep.ts`, no formato de `examples/assistant/tools/currency.ts`.

**Aceite.**
- `lookupCnpj(cnpj)` aceita com ou sem pontuação e devolve razão social, nome fantasia, situação, endereço e atividade principal; CNPJ inválido volta com mensagem clara, sem chamar a API.
- `lookupCep(cep)` devolve rua, bairro, cidade e UF.
- Cache com `store` (como em `currency.ts`).
- Testadas no editor do Studio com dados reais.

---

## 11. Tarefas do exemplo: reabrir e apagar

**Contexto.** O toolset `tasks` do app de exemplo tem `addTask`, `listTasks` e `completeTask`. Quando o usuário diz "na verdade não terminei" ou "apaga essa tarefa", o agente não tem o que chamar e costuma fingir que fez.

**Onde.** `examples/assistant/src/main/java/dev/forja/examples/assistant/TasksTools.java`; casos em `examples/assistant/crivo/assistant.yaml`.

**Aceite.**
- `reopenTask(id)` e `deleteTask(id)`, com mensagens claras quando o id não existe.
- `deleteTask` entra em `confirm` no `examples/assistant/agents/assistant.yaml`.
- Dois casos novos no Crivo do `assistant`.

---

## 12. Primeiro teste do `forja-studio`: o zip de importação

**Contexto.** O módulo `forja-studio` não tem nenhum teste. A importação de zip (`Bundle`) decide quais arquivos entram e protege contra caminhos estranhos e zips gigantes: é um bom primeiro alvo.

**Onde.** `forja-studio/src/main/java/dev/forja/studio/Bundle.java` (método `read` e o padrão `ENTRY`). Para testar sem subir o Spring, torne `read` estático e visível no pacote. Teste novo em `forja-studio/src/test/java/dev/forja/studio/BundleTest.java` (o `pom.xml` do módulo vai precisar de `spring-boot-starter-test` com escopo `test`).

**Aceite.**
- Aceita `agents/x.yaml`, `tools/x.ts`, `crivo/x.yaml`, e o mesmo dentro de uma pasta raiz (`forja-export/agents/x.yaml`).
- Ignora `../agents/x.yaml`, `agents/X.yaml` (maiúscula), `agents/sub/x.yaml`, `outros/x.yaml`.
- Zip sem nada reconhecível dá a mensagem "is it a Forja export?".
- `mvn -B test -pl forja-core,forja-studio -am` passa.

---

## 13. `forja.sh` em inglês

**Contexto.** O Studio é PT/EN, mas o `forja.sh` só fala português, e o README em inglês precisa avisar isso. Maior que os outros, mas sem mistério.

**Onde.** `forja.sh` (funções `say`, `ok`, `die`, `show` e as mensagens de cada comando).

**Aceite.**
- Idioma pelo `FORJA_LANG` (no `.env` ou no ambiente) ou, sem ele, pelo `LANG` (`pt*` → português; o resto → inglês).
- Todas as mensagens e o texto de ajuda nos dois idiomas, sem duplicar a lógica (uma função `t "pt" "en"` basta).
- Comportamento igual nos dois idiomas; `bash -n forja.sh` passa.
