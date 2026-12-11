# Gatilho do Telegram: seu agente num bot

Um gatilho do tipo **Bot do Telegram** liga um bot a um agente (ou fluxo): cada mensagem que chega roda
o agente e a resposta volta no chat.

## Criar

1. No Telegram, fale com o **@BotFather**, mande `/newbot` e copie o token (`123456789:AA…`).
2. No Studio: **Gatilhos → Novo gatilho → Bot do Telegram**. Escolha o agente, cole o token e clique
   **Conferir**: a Forja pergunta ao Telegram quem é o bot (`getMe`) e mostra o `@` dele. Só nesse clique.
3. Em **Quem pode falar com ele**, ponha ids de chat/usuário ou `@usuários` (separados por vírgula), ou `*`
   para qualquer um. Quem não está na lista recebe uma resposta curta com o próprio id — é assim que você
   descobre o id para incluir — e nada roda.
4. Salve. O cartão mostra **conectado** (ou o erro), o `@` do bot e a última mensagem.

O token vai para as **chaves** (Modelos e chaves), com o nome `telegram.<gatilho>`; o arquivo
`triggers/<nome>.yaml` guarda só o nome da chave, e a API de leitura nunca devolve o token:

```yaml
name: suporte-bot
agent: assistant
telegram:
  secret: telegram.suporte-bot     # ou o nome de uma variável de ambiente com o token
  allow: [123456789, "@maria"]     # "*" = qualquer um
  webhook: false                    # true: recebe por webhook (precisa de forja.public-url com HTTPS)
```

Um token escrito à mão no YAML (`token:` dentro de `telegram:`) é movido para as chaves na próxima
leitura e sai do arquivo.

## Como o bot se comporta

- **Cada chat é uma conversa** (sessão `tg-<id do chat>`, com memória). `/novo` (ou `/new`) zera a
  conversa; `/start` dá oi.
- Mostra **"digitando…"** enquanto o agente trabalha.
- Respostas longas vão em várias mensagens (limite de 4096 caracteres do Telegram), cortadas em parágrafo,
  linha ou espaço. Texto puro: nada de Markdown que o Telegram poderia recusar.
- **Ferramentas com aprovação** (`confirm`): depois da resposta, chega uma mensagem com o que o agente quer
  fazer e os botões **Aprovar / Recusar**. O clique usa o mesmo fluxo de aprovações do Studio e da API
  (`/forja/api/confirmations`); a mensagem ganha "✅ Aprovado (@quem)" e o resultado vem em seguida.
- **Fluxos com passo humano** (`approve`): a pergunta chega com os botões durante a execução, e o fluxo
  segue com a resposta.
- Só quem está em `allow` pode apertar os botões, e só no chat onde eles foram mandados.
- As mensagens do próprio bot (privado, erro, aprovado) saem em português para quem usa o Telegram em
  português e em inglês para os demais.
- Origem `trigger:<nome>`: usa a **versão publicada** do agente e aparece em Métricas como os outros gatilhos.

## Polling ou webhook

Por padrão o bot faz **long polling** (`getUpdates`): funciona em qualquer máquina, sem domínio nem porta
aberta. Com `webhook: true` e `forja.public-url` definido (HTTPS), a Forja registra
`<public-url>/forja/hooks/telegram/<nome>` no Telegram, que passa a entregar as mensagens com o token do
gatilho no cabeçalho `X-Telegram-Bot-Api-Secret-Token` (sem ele, 404).

## Propriedades

| Propriedade | Padrão | O que faz |
|---|---|---|
| `forja.telegram.enabled` | `true` | `false` deixa todos os bots desligados |
| `forja.telegram.api-url` | `https://api.telegram.org` | outro servidor da Bot API (um local, ou um falso nos testes) |
| `forja.public-url` | – | endereço público, usado no modo webhook |

## Endpoints

| | |
|---|---|
| `GET /forja/api/triggers/telegram/status` | estado de cada bot: `connected`/`error`, `@`, último remetente e horário |
| `POST /forja/api/triggers/telegram/check` | `{"token": "..."}` ou `{"trigger": "nome"}`: chama `getMe` e devolve o `@` (não guarda nada) |
| `POST /forja/hooks/telegram/{nome}` | onde o Telegram entrega as mensagens no modo webhook |
