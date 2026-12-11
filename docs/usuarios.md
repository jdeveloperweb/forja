# Usuários, papéis e trilha de auditoria

Cada pessoa entra no Studio com o próprio usuário, e o papel diz o que ela pode fazer. O servidor confere cada mudança (não é só esconder botão) e anota quem fez o quê na trilha de auditoria.

## Como o Studio fica protegido

| Situação | Como entra | O que muda para quem já usa |
|---|---|---|
| Sem usuários e sem `forja.password` (modo local) | Ninguém pede login: quem alcança a porta é admin (`local`) | Nada: continua igual |
| Só `forja.password` (como sempre foi; o modo VPS do `forja.sh` cria uma) | Tela de login só com a senha, que entra como admin | A senha continua entrando. `curl -u forja:<senha>` e o `forja.sh` continuam funcionando |
| Pelo menos um usuário | Tela de login com usuário e senha | A `forja.password`, se existir, continua sendo a **chave mestra** (entra como admin, aparece na trilha como `admin · senha mestra`) |

- O 1º usuário liga o login. Ele é sempre admin (o servidor recusa outro papel), e o último admin ativo não pode ser rebaixado nem desativado: ninguém fica trancado do lado de fora.
- A chave de clientes (`forja.api-key`) não é um usuário: continua abrindo só as rotas feitas para outros sistemas (`/agents/*/ask`, `/tools/call/*`, `/confirmations*`, `/metrics/prometheus`), com `Authorization: Bearer` ou `x-api-key`. Na trilha aparece como `api`.
- As APIs compatíveis com OpenAI e Anthropic e os webhooks (`/forja/hooks/*`) continuam conferindo a própria chave/token; entram na trilha como `api` e `trigger:<nome>`.
- Modo demo (`forja.demo=true`) continua só leitura, igual.

## Papéis

Cada papel inclui os anteriores.

| Papel | Pode |
|---|---|
| `viewer` (leitor) | Ver tudo: agentes, fluxos, execuções, métricas, o YAML. Prévia de YAML e checagem de ferramenta (não mudam nada). |
| `approver` (aprovador) | + aprovar ou recusar as ações que esperam um "sim" (`confirm` do agente e passo de aprovação do fluxo). |
| `editor` | + criar e editar agentes, fluxos, ferramentas (HTTP e TypeScript), gatilhos, casos do Crivo, memória e conhecimento; rodar no Playground e no Crivo; restaurar uma versão como rascunho; ajustar perfil de modelo. |
| `admin` | + **publicar/despublicar versões** (pôr em produção é decisão de admin), chaves e provedores pagos, importar pacote (zip ou link), limpar dados, usuários e trilha de auditoria. |

Na API os papéis são `viewer`, `approver`, `editor`, `admin`; ela aceita também `leitor` e `aprovador`.

### Tabela rota → papel

Fica em um lugar só: `forja-studio/.../AccessRules.java`. A primeira regra que casa vale; rota que nenhuma regra cita pede `viewer` para ler (GET) e `editor` para qualquer mudança — rota nova nunca fica aberta para leitor por engano.

| Método | Rota (sob `/forja/api`) | Papel mínimo |
|---|---|---|
| qualquer | `/users/**`, `/audit` | admin |
| PUT, DELETE, POST | `/secrets/**`, `/providers/**` | admin |
| POST | `/agents/{a}/publish`, `/agents/{a}/unpublish` | admin |
| POST | `/bundle`, `/bundle/from-url` | admin |
| DELETE | `/data/**` | admin |
| POST | `/confirmations/{id}`, `/approvals/{id}` | approver |
| POST | `/agents/preview`, `/agents/parse`, `/tools/preview`, `/tools/parse`, `/scripts/check` | viewer |
| GET, HEAD, OPTIONS | todo o resto | viewer |
| outro método | todo o resto | editor |

`/auth/*` (entrar, sair, quem sou eu, trocar a própria senha) é aberto. Quem entrou com senha temporária só usa `/auth/*` até escolher a sua.

## Senhas e sessão

- Senha guardada como PBKDF2-HMAC-SHA256 (do próprio JDK), sal aleatório por pessoa, 600.000 iterações. Mínimo de 8 caracteres.
- Sessão: token aleatório num cookie `forja_session` `HttpOnly`, `SameSite=Strict`, `Secure` em HTTPS (também atrás de proxy com `X-Forwarded-Proto: https`), validade de 7 dias. No banco fica só o SHA-256 do token.
- HTTP Basic com usuário e senha também funciona (scripts); a verificação fica em cache por 5 minutos.
- 5 senhas erradas para o mesmo usuário vindas do mesmo endereço em 15 minutos: espera 15 minutos (HTTP 429).
- Senha temporária (criar sem senha, ou "Redefinir senha"): aparece uma vez só; no 1º acesso a pessoa escolhe a dela. Redefinir ou desativar encerra as sessões da pessoa.

## Trilha de auditoria

`GET /forja/api/audit?actor=&action=&target=&page=0&size=50` (admin) e a página **Trilha de auditoria** no Studio, com filtro por pessoa, tipo e alvo e paginação. Cada evento: quando, quem (`actor`) e como entrou (`via`: `session`, `basic`, `password`, `api-key`, `open`, `webhook`, `schedule`), ação, alvo, detalhe e endereço.

O que entra: editar/apagar/publicar/despublicar/restaurar agente (com a versão: "edited agent coder (v7)"), fluxos, ferramentas, gatilhos (salvar, apagar, disparar — à mão, por webhook ou pela agenda), chaves e provedores (só o nome, nunca o valor), perfis de modelo, execuções (Playground, `/ask`, APIs compatíveis), Crivo, memória e conhecimento, limpeza de dados, importação, aprovações, usuários, entrar/sair/senha errada. Leituras, prévias e testes não entram. Guarda os 200.000 eventos mais recentes.

## Aprovações nominais

Quem aprova ou recusa fica registrado com a hora: o trace da execução mostra "bia aprovou às 14:02" na ação que esperava, o evento `approve.answered` dos fluxos leva `by` e `at`, e a Bancada lista as respondidas há pouco. `POST /confirmations/{id}` e `POST /approvals/{id}` devolvem `by` e `at`; `GET /forja/api/decisions?ids=a,b` (ou `?limit=10`) lista as decisões.

## Linha de comando

Usa a senha mestra do `.env` (`FORJA_PASSWORD`):

```bash
./forja.sh user add ana --admin            # cria; mostra a senha temporária uma vez
./forja.sh user add leo --papel leitor     # editor (padrão), aprovador, leitor
./forja.sh user reset ana --admin          # senha temporária nova e volta a ser admin
./forja.sh user list
```

Esqueceu a senha do único admin e não há senha mestra? `./forja.sh password` define uma; depois `./forja.sh user reset <nome> --admin`.

Sem o `forja.sh`, o mesmo por HTTP:

```bash
curl -u forja:$FORJA_PASSWORD -H 'Content-Type: application/json' \
  -d '{"name":"ana","role":"admin"}' http://localhost:8080/forja/api/users
```

## Endpoints

| Método | Rota | Para |
|---|---|---|
| GET | `/forja/api/auth/me` | modo (`open`, `password`, `users`) e quem está logado |
| POST | `/forja/api/auth/login` | `{name, password}` → cookie de sessão |
| POST | `/forja/api/auth/logout` | encerra a sessão |
| POST | `/forja/api/auth/password` | `{current, next}`: troca a própria senha |
| GET, POST | `/forja/api/users` | lista; cria `{name, role, password?}` (sem senha → temporária na resposta) |
| PUT | `/forja/api/users/{nome}` | `{role?, active?}` |
| POST | `/forja/api/users/{nome}/reset` | senha temporária nova |
| GET | `/forja/api/audit` | trilha de auditoria |
| GET | `/forja/api/decisions` | quem respondeu cada aprovação |
