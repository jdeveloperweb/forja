# Roadmap

O que está sendo feito agora e o que vem depois. Quer ajudar em algum item? Comente na issue dele ou abra uma. Ideia nova: [abra uma issue](https://github.com/jdeveloperweb/forja/issues/new/choose).

*English: what is being built now (next release) and later ideas. Comments in English are welcome.*

## Em andamento (próxima versão)

| Recurso | O que muda para quem usa |
|---|---|
| **Perfis por modelo** | Cada modelo tem um perfil (janela de contexto, se chama ferramentas bem, temperatura que funciona, jeito de pedir) e o agente se ajusta sozinho quando troca de modelo. Um 3B e um 70B não recebem o mesmo prompt. |
| **Modelos de tarefa ao criar agente** | Ao criar um agente, escolha a tarefa (atendimento com documentos, código, pesquisa, extração de dados, automação com aprovação) e ele já vem com instruções, ferramentas, `mustUse`, `confirm` e casos do Crivo prontos. |
| **Crivo recomendando o modelo** | Depois de rodar o Crivo, ele diz qual modelo usar: o menor (ou mais barato) que passa nos seus casos, com o motivo, e aplica no agente com um clique. |
| **Escada de modelos (fallback)** | Uma lista em ordem: tenta o modelo local; se falhar, demorar demais ou não passar no `mustUse`, sobe para o próximo. Paga o modelo grande só quando o pequeno não dá conta. |
| **Limites de tempo e orçamento por agente** | Tempo máximo por execução e gasto máximo (por execução e por dia) em cada agente. Passou do limite, para e avisa, em vez de gastar sem você ver. |
| **Saída estruturada com JSON Schema** | O agente responde num JSON que segue o schema que você deu. A Forja confere e, se vier errado, pede de novo com o erro. Bom para integrar com sistemas. |
| **Versões e publicação de agentes** | Cada mudança vira uma versão. Você testa o rascunho, publica quando passa no Crivo, e volta para a anterior se precisar. As APIs servem só a versão publicada. |
| **Gatilhos: agendamento e webhook** | Rode um agente ou fluxo num horário (cron) ou quando chega uma chamada HTTP de outro sistema, sem precisar de n8n no meio. |
| **Painel de saúde por agente** | Taxa de sucesso, tempo, custo, consertos do `mustUse` e falhas de ferramenta por agente, ao longo do tempo. Métricas em formato Prometheus para o seu Grafana. |
| **Compartilhar agentes** | Importar um agente direto de uma URL do GitHub (com as ferramentas e os casos do Crivo) e uma galeria de agentes da comunidade. |

## Depois

- **Mais gatilhos:** e-mail recebido, mensagem no WhatsApp e no Telegram.
- **Sessões multi-tenant:** vários clientes no mesmo servidor, cada um com seus agentes, chaves, memória e limites.
- **Helm chart** para rodar em Kubernetes.
- **Comparar dois modelos lado a lado** no Playground, com a mesma pergunta.
- **Exportar fluxos** como projeto, como já acontece com os agentes.
- **Mais ferramentas TypeScript prontas**, como CNPJ e CEP.
- **`forja.sh` em inglês** (hoje o script fala só português; o Studio já é PT/EN).
- **Studio em espanhol.**

## Feito

Veja o [README](README.md) e o histórico de commits.
