# Roadmap

O que acabou de entrar e o que vem depois. Quer ajudar em algum item? Comente na issue dele ou abra uma. Ideia nova: [abra uma issue](https://github.com/jdeveloperweb/forja/issues/new/choose).

*English: what just shipped and later ideas. Comments in English are welcome.*

## Acabou de entrar

| Recurso | O que muda para quem usa |
|---|---|
| **Fases e previsão no Playground** | Na espera, você vê em que fase está (carregando o modelo, pensando, chamando a ferramenta, consertando) e quanto costuma levar, pelo histórico daquele agente com aquele modelo. |
| **Comparar modelos lado a lado** | A mesma pergunta em 2 ou 3 modelos, cada um na sua coluna, com tempo, tokens, custo e se passou no `mustUse`. Marca o mais rápido que passou. |
| **Refazer a partir de um passo** | Abra uma execução, escolha um passo e continue dali com outro modelo, outras instruções ou outro resultado de ferramenta. Compara a original com a refeita. |
| **Primeiro sucesso em 5 minutos** | Na primeira vez, a Bancada mostra 3 passos: escolher um agente, perguntar algo e guardar como teste. |
| **Avisos com o conserto** | Cada problema na Bancada vem com o botão que resolve: trocar de modelo, baixar o modelo, rodar o Crivo, pausar o gatilho, ajustar o limite. |
| **Conversas reais viram testes** | Execução que falhou, foi consertada, recusada ou corrigida por você vira sugestão de caso do Crivo, já preenchida. Um clique para aceitar. |
| **Starter do Spring Boot** | `forja-spring-boot-starter` e `forja-studio-spring-boot-starter`: agentes dentro da sua aplicação Java, com a fachada `Agents`. Ver [docs/java-starter.md](docs/java-starter.md). |
| **Gatilho do Telegram** | Um bot do Telegram responde com o seu agente, com lista de quem pode falar e botões para aprovar ações. Ver [docs/telegram.md](docs/telegram.md). |
| **Traces em OpenTelemetry** | Cada execução, chamada de modelo e ferramenta vira um span (convenções GenAI) para Jaeger, Tempo ou Langfuse. Ver [docs/telemetria.md](docs/telemetria.md). |
| **Usuários, papéis e auditoria** | Admin, editor, aprovador e leitor; aprovações com nome e hora; trilha de quem mudou o quê. Ver [docs/usuarios.md](docs/usuarios.md). |

## Depois

- **Publicar os starters no Maven Central** (configuração pronta; falta o namespace e as credenciais).
- **Mais gatilhos:** e-mail recebido e WhatsApp.
- **Sessões multi-tenant:** vários clientes no mesmo servidor, cada um com seus agentes, chaves, memória e limites.
- **Helm chart** para rodar em Kubernetes.
- **Exportar fluxos** como projeto, como já acontece com os agentes.
- **Mais ferramentas TypeScript prontas**, como CNPJ e CEP.
- **`forja.sh` em inglês** (hoje o script fala só português; o Studio já é PT/EN).
- **Studio em espanhol.**

## Feito

Perfis por modelo, modelos de tarefa, recomendação do Crivo, escada de modelos, limites de tempo e orçamento, saída com JSON Schema, versões e publicação, gatilhos por agenda e webhook, saúde por agente com Prometheus e galeria de agentes. Veja o [README](README.md) e o histórico de commits.
