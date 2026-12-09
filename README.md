<h3 align="center">Agentes que não inventam resultado, com modelos pequenos, no seu servidor.</h3>

<p align="center">
  <a href="https://github.com/jdeveloperweb/forja/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/jdeveloperweb/forja/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/jdeveloperweb/forja/pkgs/container/forja"><img alt="Imagem" src="https://github.com/jdeveloperweb/forja/actions/workflows/image.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="Licença Apache-2.0" src="https://img.shields.io/badge/licen%C3%A7a-Apache--2.0-f0561d"></a>
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-14171b">
  <img alt="Spring AI" src="https://img.shields.io/badge/Spring%20AI-2.1-2f7d55">
</p>

<p align="center">
  <img src="docs/cover.png" alt="Forja: forje agentes de IA que fazem o trabalho" width="100%">
</p>

<p align="center">
  <b>Um estúdio open source para agentes de IA que fazem coisas de verdade.</b><br>
  Monte na tela, veja cada passo ao vivo, rode de graça em modelos locais ou em modelos pagos com a sua chave,<br>
  e coloque em produção atrás da API da OpenAI ou da Anthropic, com um comando.
</p>

<p align="center">
  <a href="#subir">Subir</a> ·
  <a href="#por-que-a-forja">Por que a Forja</a> ·
  <a href="#o-que-é-um-agente-de-ia">O que é um agente?</a> ·
  <a href="#o-que-vem-nela">Recursos</a> ·
  <a href="#em-produção">Produção</a> ·
  <a href="#novidades">Novidades</a> ·
  <a href="README.en.md">English</a>
</p>

---

![Forja em ação](docs/img/demo.gif)

A maioria das demos de "agente de IA" para numa caixa de chat. A Forja é a bancada em volta dela: você **encaixa modelo, memória, ferramentas, documentos e equipe**, **vê cada movimento do agente** (o que lembrou, qual modelo pensou, qual ferramenta chamou, o que voltou, quanto custou) e, quando funciona, **leva para produção**: como uma API que os seus apps já falam, como um projeto Docker ou dentro do seu código Java.

Roda **na sua máquina, de graça** (Ollama com modelos abertos, até um 7B na CPU), e passa para **OpenAI, Anthropic, Gemini, Groq ou OpenRouter** com a sua chave quando você quiser mais força, agente por agente. E não deixa o modelo pequeno fingir: a resposta só vale depois que a ferramenta rodou de verdade e passou.

```bash
git clone https://github.com/jdeveloperweb/forja.git && cd forja && ./forja.sh up
```

Só isso (no Windows: `forja up`). O script baixa a imagem publicada `ghcr.io/jdeveloperweb/forja` (amd64 e arm64), sobe o Ollama, os modelos, a busca na web e o Studio, e mostra onde está cada coisa.

<p align="center"><img src="docs/screenshots/workbench.png" alt="A bancada explica o que é um agente" width="100%"></p>

## Subir

Precisa só do Docker (numa VPS Linux, o script instala se faltar).

**No seu computador**

```bash
./forja.sh up        # Linux e macOS
forja up             # Windows (forja.cmd): abre o Docker Desktop e o navegador sozinho
```

O Studio abre em http://localhost:8080; só esta máquina acessa, sem senha.

**Numa VPS**

```bash
./forja.sh up                                # aberto na rede, com senha gerada
./forja.sh up --domain agentes.seusite.com   # com HTTPS (o domínio já apontando para o IP)
```

Numa VPS, a Forja sempre sobe com senha (usuário `forja`). No fim, o `up` mostra:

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

A primeira vez baixa uns 5 GB de modelos. Nas próximas, sobe em segundos.

| Comando | O que faz |
|---|---|
| `up` | sobe tudo e mostra os endereços (`--gpu`, `--port 9090`, `--domain …`, `--local`, `--public`, `--build`) |
| `status` | endereços, senha e o que está rodando |
| `logs` | acompanha os logs do Studio (`logs ollama` para os do Ollama) |
| `pull qwen2.5:14b` | baixa mais um modelo, que aparece na hora em Modelos e chaves |
| `password` | troca a senha |
| `update` | baixa a imagem nova e sobe de novo, mantendo agentes, ferramentas e conversas |
| `down` | para tudo; nada se perde |

Requisitos: 8 GB de RAM para um modelo de 7B (16 GB para o de 14B) e 15 GB de disco. GPU é opcional: `up --gpu` com placa NVIDIA.

**Imagem:** por padrão o `up` usa a imagem publicada (`ghcr.io/jdeveloperweb/forja:latest`). Para fixar uma versão, ponha `FORJA_IMAGE=ghcr.io/jdeveloperweb/forja:0.2.0` no `.env`. Mexeu no código? `./forja.sh up --build` constrói a imagem aqui. Sem o script, é Docker Compose puro: `docker compose up -d`.

## Por que a Forja

Já existem boas ferramentas de agentes e de IA. A Forja é para um caso específico: **agentes confiáveis com modelos pequenos, rodando no seu servidor, testados antes de ir para produção**, e fáceis de pôr num backend Java.

- **Feita para modelo pequeno.** A resposta só vale depois que a ferramenta exigida passou (`mustUse`); código escrito sem rodar é rodado pela Forja; o código prova a si mesmo com checks `{ got, expected }`; ações em `confirm` esperam o seu sim; chamadas quebradas são consertadas. Tudo isso no laço, não no prompt.
- **Teste embutido.** O Crivo roda os mesmos casos em vários modelos, com barreiras (a ferramenta passou, idioma, tempo, juiz), ranqueia e dá um veredito 200/422 para o CI. Escolha o menor modelo que dá conta, com números.
- **YAML no git.** Agentes, fluxos, ferramentas e casos do Crivo são arquivos. Exporte tudo num zip ou um agente como projeto com Dockerfile.
- **Java e Spring.** Embuta numa aplicação Spring Boot; as suas classes `@Toolset` viram ferramentas. Sem mais um serviço Python para operar.
- **Fala OpenAI e Anthropic.** Qualquer SDK ou app chama um agente mudando só a URL.
- **Em português.** Studio e documentação em PT-BR, e também em inglês.

| | Forja | Flowise / Langflow | Dify | n8n | CrewAI / LangGraph |
|---|---|---|---|---|---|
| O que é | estúdio e runtime de agentes | construtor visual de fluxos com LLM | plataforma de apps com LLM | automação de fluxos com nós de IA | bibliotecas para escrever agentes em código |
| Feita em | Java 21 / Spring AI | TypeScript / Python | Python e TypeScript | TypeScript | Python |
| Agente definido em | YAML (e o Studio) | tela (exporta JSON) | tela (exporta YAML) | tela (exporta JSON) | código Python |
| Licença | Apache-2.0 | Apache-2.0 / MIT | Apache-2.0 com condições | Sustainable Use (fair-code) | MIT |

**Quando escolher outra:** para automação com centenas de integrações prontas, o n8n (e ele pode chamar um agente da Forja pela API da OpenAI). Para montar RAG e chatbots na tela com uma comunidade grande, Flowise, Langflow ou Dify. Para controlar cada passo do grafo em Python, LangGraph ou CrewAI.

## O que é um agente de IA?

Um modelo de chat só escreve texto. **Um agente recebe um objetivo e trabalha nele num laço**: pensa no que precisa, usa uma ferramenta, lê o que voltou e dá outra volta até ter a resposta.

```
você: "Quanto é 250 dólares em reais?"
  pensa    → preciso da cotação de hoje
  age      → convertCurrency(250, "USD")
  observa  → { amount: 1423.22, currency: "BRL" }
resposta:  "250 dólares dão cerca de R$ 1.423,22 hoje."
```

O modelo decide cada passo; a Forja roda as ferramentas, guarda a memória e mostra tudo. Um agente tem cinco partes, e o Studio deixa encaixar cada uma:

| Parte | O que é |
|---|---|
| 🧠 **Cérebro** | o modelo: local no Ollama, ou pago com a sua chave. Um modelo pequeno de *roteamento* pode mandar só as perguntas difíceis para um grande |
| 💭 **Memória** | a conversa, mais as lembranças de longo prazo que ele guarda e consulta sobre cada pessoa |
| 🛠 **Mãos** | ferramentas: APIs HTTP, o seu TypeScript, busca na web, servidores MCP, execução de código |
| 📚 **Documentos** | seus PDFs e páginas, consultados quando ele precisa (RAG) |
| 👥 **Equipe** | outros agentes para quem ele passa parte do trabalho |

**Agente ou fluxo?** O agente *decide o caminho* (bom quando os passos mudam a cada pedido: atendimento, pesquisa, código). O **fluxo** é um caminho que *você* decide: agentes um depois do outro, vários lado a lado, e uma pessoa aprovando no meio (bom quando o processo é conhecido e precisa sair igual toda vez).

## O que vem nela

### 🎛 Um estúdio para montar agentes, não um arquivo de configuração para adivinhar

<p align="center"><img src="docs/screenshots/agent-editor.png" alt="O editor de agentes" width="100%"></p>
Escolha um modelo pronto, encaixe as partes, escreva as instruções, e tudo vira um arquivo YAML legível:

```yaml
name: coder
description: Escreve TypeScript e roda num sandbox antes de responder.
models:
  chat: qwen2.5:7b
tools: [code-runner]
options:
  temperature: 0.1
  mustUse: [runCode]      # ele tem que rodar o código antes de responder
instructions: |
  Você é um programador cuidadoso. Escreva o código, rode com runCode,
  corrija até funcionar e responda com o código final.
```

### 🔴 Um Playground onde você vê ele trabalhar
Cada movimento acende na hora, num mapa do agente e numa faixa ao vivo: *lembrou 3 coisas → qwen2.5 pensando → usou `searchWeb` → leu o resultado → respondeu*, com tempo, tokens e custo de cada passo. Teste a mesma pergunta em outro modelo com um clique (o agente continua como está) e, quando gostar, o **Levar para produção** está ali do lado.

<p align="center"><img src="docs/screenshots/playground.png" alt="O Playground: o mapa do agente e a faixa ao vivo" width="100%"></p>

### 🛠 Ferramentas com liberdade total
- **Sem código:** aponte para qualquer API HTTP, mapeie os parâmetros e teste com dados reais.
- **Em TypeScript:** qualquer lógica, num sandbox (GraalJS): chame APIs com `http`/`fetch`, guarde estado com `store`, leia chaves com `secret`, chame outras ferramentas e até pergunte a um modelo com `ask`. Tipos e erros são conferidos enquanto você digita.
- **Escritas por IA:** descreva a ferramenta, um modelo escreve o arquivo, você testa e salva. O agente `toolsmith` faz isso numa conversa.
- **Agentes criados por IA:** peça ao `agentsmith` "um agente que…": ele define uma responsabilidade só, escolhe as ferramentas e o modelo que existem de verdade, confere tudo e salva depois do seu "sim". Se faltar uma ferramenta, ele diz qual e o `toolsmith` escreve.

<p align="center"><img src="docs/screenshots/typescript-tool.png" alt="Uma ferramenta TypeScript testada com dados reais" width="100%"></p>

```ts
toolset({ description: "Dinheiro: cotações do dia" });

tool({
  name: "convertCurrency",
  description: "Converte um valor entre moedas pela cotação de hoje",
  params: {
    amount: "number: o valor a converter",
    from: "string: código ISO da moeda, ex.: USD",
    to: "string?: código ISO de destino; BRL quando omitido",
  },
  run({ amount, from, to = "BRL" }) {
    const r = http.get(`https://open.er-api.com/v6/latest/${from}`);
    const rate = r.json<{ rates: Record<string, number> }>().rates[to];
    return { amount: Math.round(amount * rate * 100) / 100, currency: to };
  },
});
```

### 🔀 Fluxos com uma pessoa no meio
Enfileire agentes: pesquisa → texto → revisão → **você aprova** → publica. A execução espera o seu sim (até 24 h), mostrando o que mudou.

### 🧪 Crivo: teste antes de publicar
Um conjunto de perguntas com o que uma boa resposta precisa ter. Rode contra vários modelos, compare qualidade, velocidade e custo, e escolha com números em vez de palpite.

### 🔌 Fala as APIs que os seus apps já usam

| Endereço | Para |
|---|---|
| `/forja/v1` | tudo que foi feito para a **OpenAI**: SDKs, Open WebUI, n8n, LibreChat, Continue, Flowise… |
| `/forja/anthropic` | tudo que foi feito para a **Anthropic / Claude**: SDKs e apps da Messages API |
| `/forja/api/tools/call/{nome}` | chamar qualquer ferramenta direto, sem agente |

O nome do agente é o modelo (`flow:<nome>` para um fluxo). Ferramentas, memória e equipe continuam funcionando por trás.

<p align="center"><img src="docs/screenshots/connect.png" alt="Conectar: formato OpenAI, formato Anthropic e ferramentas por HTTP" width="100%"></p>

```python
from openai import OpenAI
client = OpenAI(base_url="http://localhost:8080/forja/v1", api_key="SUA_SENHA")
r = client.chat.completions.create(model="assistant", user="cliente-42",
    messages=[{"role": "user", "content": "O que eu tenho para fazer hoje?"}])
print(r.choices[0].message.content)
```

```python
import anthropic
client = anthropic.Anthropic(base_url="http://localhost:8080/forja/anthropic", api_key="SUA_SENHA")
m = client.messages.create(model="assistant", max_tokens=1024, metadata={"user_id": "cliente-42"},
    messages=[{"role": "user", "content": "O que eu tenho para fazer hoje?"}])
print(m.content[0].text)
```

### 🛡 Feita para modelos pequenos que erram
Modelos locais são de graça, mas desleixados. A Forja conserta chamadas de ferramenta quebradas, pede a sua confirmação antes de ações arriscadas (`confirm: [sendMessage]`) e, com `mustUse`, pega o agente que *diz* que rodou algo sem rodar, e faz ele rodar de verdade.

## No dia a dia

- **Assistente pessoal:** notas, tarefas com data, lembretes e mensagens, lembrando como você gosta das coisas.
- **Atendimento com os seus documentos:** jogue os PDFs em Conhecimento; o agente consulta e responde a partir deles.
- **Ajudante de código:** o `coder` escreve TypeScript e roda antes de responder, então o código que chega funciona.
- **Suas ferramentas em minutos:** "consultar empresa pelo CNPJ", "ver um pedido no nosso ERP": peça ao `toolsmith`, teste com dados reais e dê a qualquer agente.
- **Esteira de conteúdo:** o fluxo `write-a-post` pesquisa, escreve, revisa e espera a sua aprovação.
- **Dentro das suas automações:** n8n, Zapier ou um cron chamam um agente pela API da OpenAI, ou uma ferramenta direto por HTTP.

## Em produção

- **Um comando em qualquer VPS:** `./forja.sh up --domain agentes.seusite.com` dá HTTPS (Caddy), senha no Studio e chave de API para os clientes.
- **Atrás do seu produto:** o seu backend chama `/forja/v1` ou `/forja/anthropic` com os SDKs oficiais. Mande `user` (OpenAI) ou `metadata.user_id` (Anthropic) e cada cliente fica com a própria conversa e memória.
- **Misture grátis e pago:** deixe os agentes do dia a dia em modelos locais e dê um modelo pago só aos difíceis, cada um com a sua chave. Cada execução registra tokens e custo.
- **Leve um agente para qualquer lugar:** na página dele, *Levar* baixa um projeto que roda sozinho (YAML + Dockerfile + as ferramentas TypeScript).
- **Embuta em Java:** adicione o `forja-studio` numa aplicação Spring Boot e chame o `AgentRunner`. As suas classes `@Toolset` viram ferramentas dos agentes.
- **Seus dados ficam com você:** tudo mora em dois volumes Docker (`forja` para agentes, ferramentas, chaves e histórico em SQLite; `ollama` para os modelos). O `update` mantém os dois.

## Como é feita

Java 21 · Spring Boot 4 · [Spring AI](https://spring.io/projects/spring-ai) 2.1 (agentes, chamada de ferramentas, sessões, MCP) · Ollama · SQLite · GraalJS para as ferramentas TypeScript · um Studio em JavaScript puro, sem dependências.

```
forja-core      agentes, fluxos, memória, conhecimento, ferramentas, o sandbox TypeScript, o laço de execução
forja-studio    a interface do Studio, a API dela e os endereços compatíveis com OpenAI / Anthropic
examples/       um app pronto com 8 agentes, um fluxo, ferramentas e testes do Crivo
```

**Sem Docker** (Java 21 e um Ollama rodando):

```bash
mvn -q install -DskipTests
cd examples/assistant && java -jar target/forja-example-assistant-*.jar
```

## Novidades

Em construção agora, para a próxima versão (detalhes no [ROADMAP.md](ROADMAP.md)):

- **Perfis por modelo:** o agente se ajusta ao modelo que está usando (contexto, temperatura, jeito de pedir).
- **Modelos de tarefa ao criar agente:** atendimento, código, pesquisa, extração e automação já com ferramentas, regras e casos do Crivo.
- **Crivo recomendando o modelo:** o menor ou mais barato que passa nos seus casos, aplicado com um clique.
- **Escada de modelos (fallback):** tenta o local e sobe para o próximo só quando falha.
- **Limites de tempo e orçamento por agente.**
- **Saída estruturada com JSON Schema,** conferida e pedida de novo quando vem errada.
- **Versões e publicação de agentes:** teste o rascunho, publique quando passar, volte se precisar.
- **Gatilhos:** agendamento e webhook.
- **Painel de saúde por agente** com métricas Prometheus.
- **Compartilhar agentes:** importar de uma URL do GitHub e galeria da comunidade.

## Contribuir

Issues e pull requests são bem-vindos. Comece pelo [CONTRIBUTING.md](CONTRIBUTING.md) (rodar local, estrutura, testes, commits) e veja as [primeiras issues](docs/good-first-issues.md): ensinar o relógio a entender "próxima sexta", ferramentas de CNPJ e CEP, o primeiro teste do Studio, e mais. Também valem um agente de exemplo novo, a tradução do Studio e casos do Crivo no seu idioma. Fez um agente que funciona? [Mostre aqui](https://github.com/jdeveloperweb/forja/issues/new?template=share-agent.yml).

Quer comparar modelos locais? O [benchmark de 40 tarefas](docs/benchmark/README.md) roda no Crivo.

## Licença

[Apache-2.0](LICENSE). Use, modifique e venda o que você construir com ela.
