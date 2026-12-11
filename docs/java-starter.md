# Forja dentro da sua aplicação Spring Boot

Não precisa de Docker: uma dependência e os agentes rodam dentro do seu app (Java 21, Spring Boot 4).

## 1. Adicionar

Só os agentes (sem interface):

```xml
<dependency>
  <groupId>dev.forja</groupId>
  <artifactId>forja-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Com o Studio em `/forja/` (editor, Playground, Crivo, métricas) e as APIs HTTP (`/forja/api/agents/{nome}/ask`,
compatíveis OpenAI e Anthropic, webhooks e gatilhos), troque por:

```xml
<dependency>
  <groupId>dev.forja</groupId>
  <artifactId>forja-studio-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Por que dois starters: o Studio traz Spring MVC e uma interface inteira; quem quer só chamar um agente
no código (um worker, um app WebFlux, um batch) não precisa disso. É a mesma convenção do Spring
(`spring-boot-starter` × `spring-boot-starter-web`). Com o starter do Studio, `forja.studio.enabled=false`
desliga a interface e deixa as APIs.

Gradle: `implementation("dev.forja:forja-spring-boot-starter:0.1.0")`.

## 2. Um agente

`agents/helper.yaml`, na pasta de onde o app roda (`forja.agents-dir` muda o lugar):

```yaml
name: helper
description: Responde dúvidas sobre o produto.
models:
  chat: qwen2.5:7b
instructions: |
  Você responde dúvidas de clientes sobre o produto. Seja breve.
language: auto
tools: [clock]
```

O formato completo (ferramentas, `confirm`, memória, conhecimento, time, `mustUse`, saída JSON) é o mesmo
do Studio: crie no Studio e copie o YAML, se preferir.

## 3. Chamar no código

```java
@RestController
class HelpController {

    private final Agents agents;   // dev.forja.Agents

    HelpController(Agents agents) {
        this.agents = agents;
    }

    @PostMapping("/help")
    String help(@RequestBody String question, @RequestParam(required = false) String user) {
        return agents.ask("helper", user, question);   // mesma sessão = mesma conversa
    }
}
```

- `ask(agente, texto)`: pergunta avulsa. `ask(agente, sessao, texto)`: conversa (use o id do seu usuário).
- Se a execução falha ou estoura o tempo (5 min), `ask` lança `Agents.AgentFailedException` com o resultado.
- `run(agente, sessao, texto, timeout)` devolve tudo: status, saída, tokens, custo e o trace.
- `runFlow(fluxo, texto)` roda um fluxo; `forget(agente, sessao)` apaga a conversa.
- As chamadas têm origem `app` e usam a **versão publicada** do agente, quando existe (como a API e os gatilhos).
- Ferramentas em Java: uma classe `@Toolset(name = "...")` com métodos `@Tool` vira um toolset que o YAML cita.

O exemplo completo está em [`examples/minimal`](../examples/minimal): um app, um YAML e um controller.

## 4. Modelo: Ollama ou chave paga

**Ollama** (padrão `http://localhost:11434`):

```yaml
forja:
  ollama-url: ${OLLAMA_URL:http://localhost:11434}
```

**Modelo pago** (OpenAI, Anthropic ou qualquer API compatível com a OpenAI): o agente cita
`provedor/modelo` (`models.chat: openai/gpt-5-mini`). O provedor fica no banco da Forja (no Studio:
Modelos e chaves); sem Studio, cadastre ao subir. A chave é lida do cofre ou de uma variável de ambiente
com o nome do `keyRef` (padrão `<PROVEDOR>_API_KEY`), nunca do YAML:

```java
@Bean
ApplicationRunner forjaProviders(Providers providers) {   // dev.forja.model.Providers
    return args -> providers.save(new Providers.Provider("openai", "openai", null, "OPENAI_API_KEY",
            List.of("gpt-5-mini"), 0.25, 2.0), null);   // null = a chave vem da variável OPENAI_API_KEY
}
```

## 5. Configurações úteis

| Propriedade | Padrão | O que faz |
|---|---|---|
| `forja.agents-dir` | `agents` | pasta dos agentes YAML |
| `forja.flows-dir`, `forja.tools-dir`, `forja.triggers-dir` | `flows`, `tools`, `triggers` | fluxos, ferramentas, gatilhos |
| `forja.data-dir` | `data` | banco SQLite (histórico, memória, chaves). Se o app já tem um `DataSource`, a Forja usa o SQLite só para si |
| `forja.ollama-url` | `http://localhost:11434` | onde está o Ollama |
| `forja.embedding-model` | – | modelo de embedding para memória e conhecimento |
| `forja.telemetry.otlp-endpoint` | – | traces OpenTelemetry (veja [telemetria.md](telemetria.md)) |
| `forja.studio.enabled` | `true` | (starter do Studio) liga a interface |
| `forja.password` / `forja.api-key` | – | (starter do Studio) senha do Studio e chave das APIs |

## 6. Ligar o Studio

Troque a dependência pelo `forja-studio-spring-boot-starter`, suba o app e abra
`http://localhost:8080/forja/`. Em produção, defina `forja.password` (e `forja.api-key` para as APIs),
ou `forja.studio.enabled=false`.
