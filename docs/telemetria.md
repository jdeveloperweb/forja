# Telemetria: traces em OpenTelemetry

Cada execução vira um trace OpenTelemetry (OTLP/HTTP), pronto para Jaeger, Grafana Tempo, Langfuse ou
qualquer coletor OTLP. Segue as [convenções semânticas GenAI](https://opentelemetry.io/docs/specs/semconv/gen-ai/)
do OpenTelemetry, então essas ferramentas já mostram modelo, tokens e ferramentas sem configuração.

**Desligada por padrão.** Nada sai da máquina até você dar um endereço.

## Ligar

Qualquer uma destas:

```bash
# propriedade da Forja (o /v1/traces é acrescentado)
--forja.telemetry.otlp-endpoint=http://localhost:4318

# ou as variáveis padrão do OpenTelemetry
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318
OTEL_EXPORTER_OTLP_TRACES_ENDPOINT=http://localhost:4318/v1/traces   # endereço completo, usado como está
OTEL_EXPORTER_OTLP_HEADERS=Authorization=Basic%20...                 # cabeçalhos, valores em URL-encoding
OTEL_SERVICE_NAME=forja
```

| Propriedade | Padrão | O que faz |
|---|---|---|
| `forja.telemetry.otlp-endpoint` | – | coletor OTLP/HTTP; liga a telemetria |
| `forja.telemetry.headers.<nome>` | – | cabeçalho em cada envio (chave do Langfuse, Grafana Cloud…) |
| `forja.telemetry.service-name` | `OTEL_SERVICE_NAME`, senão `spring.application.name`, senão `forja` | `service.name` dos spans |
| `forja.telemetry.capture-content` | `false` | manda também o texto: mensagem do usuário, resposta, argumentos e resultados de ferramentas |
| `forja.telemetry.enabled` | – | `false` desliga mesmo com endereço (também `OTEL_SDK_DISABLED=true` ou `OTEL_TRACES_EXPORTER=none`) |

Se a aplicação já tem um bean `OpenTelemetry` (por exemplo o starter de OpenTelemetry do Spring Boot) e
nenhum endereço foi dado à Forja, os spans vão por ele, junto com o resto do app.

A página **Integrações** do Studio mostra "Telemetria: ligada → endereço" ou "desligada"
(`GET /forja/api/telemetry`; nunca mostra os cabeçalhos).

## O que vai em cada trace

```
invoke_agent assistant             a execução
├── chat qwen2.5:7b                cada chamada de modelo
├── execute_tool addTask           cada chamada de ferramenta
├── chat qwen2.5:7b
└── (fluxo) invoke_agent writer    cada passo de um fluxo; colegas de time ficam dentro da sua chamada
```

| Span | Atributos |
|---|---|
| `invoke_agent <agente>` (raiz) | `gen_ai.operation.name=invoke_agent`, `gen_ai.agent.name`, `gen_ai.agent.version` (versão publicada), `gen_ai.conversation.id` (sessão), `gen_ai.request.model`, `gen_ai.provider.name`, `gen_ai.usage.input_tokens` / `output_tokens` (soma), `forja.run.id`, `forja.source` (`studio`, `api`, `trigger:<nome>`…), `forja.status`, `forja.cost_usd`, `forja.repairs` (consertos do mustUse/schema), `forja.model_calls`, `forja.tool_calls`, `forja.flow`. Eventos `forja.repair`, `forja.model.escalated`, `forja.confirm.required`, `forja.route` |
| `chat <modelo>` | `gen_ai.operation.name=chat`, `gen_ai.request.model`, `gen_ai.response.model`, `gen_ai.provider.name` (`ollama`, `openai`, `anthropic`, ou o nome do provedor), `gen_ai.usage.input_tokens`, `gen_ai.usage.output_tokens`, `gen_ai.response.finish_reasons`, `forja.cost_usd` |
| `execute_tool <ferramenta>` | `gen_ai.operation.name=execute_tool`, `gen_ai.tool.name`, `gen_ai.tool.type=function`, `forja.tool.block` |

Erros: execução que falhou ou foi cancelada, chamada de modelo que falhou e ferramenta que deu erro (exceção
ou resultado "Error…/Failed…") ficam com status `ERROR` e `error.type`.

Com `capture-content=true`, entram também `gen_ai.input.messages`, `gen_ai.output.messages`,
`gen_ai.tool.call.arguments`, `gen_ai.tool.call.result` e o detalhe dos consertos (até 8.000 caracteres cada).

## Não atrasa nem quebra execuções

Os spans são montados a partir dos eventos da execução, com os horários reais, e enviados em lote por uma
fila limitada, em segundo plano. Com o coletor fora do ar, o envio falha, é descartado e aparece um aviso
no log (limitado); a execução não espera nem falha.

## Jaeger na sua máquina

```bash
docker compose -f deploy/otel/docker-compose.yml up -d
java -jar app.jar --forja.telemetry.otlp-endpoint=http://localhost:4318
# abra http://localhost:16686, serviço "forja"
```

Com a Forja no Docker (`./forja.sh up`), some o Jaeger à pilha sem editar o `docker-compose.yml`:

```bash
docker compose -f docker-compose.yml -f deploy/otel/with-forja.yml up -d
```

## Grafana Tempo

Aponte para o receptor OTLP/HTTP do Tempo (ou do Grafana Alloy): `--forja.telemetry.otlp-endpoint=http://tempo:4318`.
No Grafana Cloud, use o endereço OTLP da sua stack e o cabeçalho de autenticação:

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=https://otlp-gateway-<região>.grafana.net/otlp
OTEL_EXPORTER_OTLP_HEADERS=Authorization=Basic%20<base64 de instanceId:token>
```

## Langfuse

O Langfuse recebe OTLP/HTTP e entende as convenções GenAI:

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=https://cloud.langfuse.com/api/public/otel     # ou https://us.cloud.langfuse.com/…, ou o seu
OTEL_EXPORTER_OTLP_HEADERS=Authorization=Basic%20<base64 de pk-lf-…:sk-lf-…>
```

Para ver as conversas no Langfuse, ligue `forja.telemetry.capture-content=true` (pense antes: o texto dos
usuários sai da máquina).
