# Checklist de lançamento

Ordem do que precisa estar pronto, e em que ordem postar. Os textos estão nesta pasta. Nada daqui foi publicado.

## 1. Antes de qualquer post

**Funciona do zero**
- [ ] CI verde na `main` (workflow `CI`).
- [ ] Workflow `Image` rodou e publicou `ghcr.io/jdeveloperweb/forja:latest` para amd64 e arm64.
- [ ] Pacote do ghcr.io marcado como **público** (Packages → forja → Package settings → Change visibility). Sem isso, o `./forja.sh up` de quem não está logado cai no build local.
- [ ] Tag `v0.2.0` (ou a versão do lançamento) criada e a imagem `:0.2.0` publicada. Release no GitHub com o que mudou.
- [ ] Numa VPS limpa (Ubuntu, 8 GB, só CPU): `git clone … && ./forja.sh up` termina e mostra os endereços. Anote o tempo total.
- [ ] Na mesma VPS: `./forja.sh up --domain …` com HTTPS válido e login funcionando.
- [ ] Num Mac com Apple Silicon (imagem arm64) e num Windows com Docker Desktop (`forja up`).
- [ ] `./forja.sh update` mantém agentes e conversas.
- [ ] O quick start do README funciona copiando e colando, em PT e EN.

**Material**
- [ ] GIF em `docs/img/demo.gif` (o README já aponta para ele): Playground com o `coder`, o `mustUse` segurando a resposta, o erro voltando e a resposta aceita. 20–40 s, menos de 8 MB, legível em celular.
- [ ] Vídeo de 60–90 s com a mesma cena, para LinkedIn e Reddit (upload nativo).
- [ ] `docs/cover.png` e `docs/cover-en.png` atualizados.
- [ ] Capturas do README atualizadas se a interface mudou.

**Repositório**
- [ ] Descrição curta e tópicos no GitHub: `ai-agents`, `llm`, `ollama`, `spring-ai`, `java`, `self-hosted`, `local-llm`, `evals`.
- [ ] Imagem de preview social (Settings → Social preview) com a capa em inglês.
- [ ] Rótulos criados: `good first issue`, `help wanted`, `bug`, `ideia`, `agente-da-comunidade` (os modelos de issue usam os três últimos).
- [ ] 8 a 12 issues abertas a partir de [docs/good-first-issues.md](../good-first-issues.md), com o rótulo `good first issue`.
- [ ] Issues do [ROADMAP](../../ROADMAP.md) abertas, uma por recurso "em andamento", para quem quiser acompanhar.
- [ ] Discussions ligado (opcional), com uma categoria "Mostre o seu agente".

**Demo (opcional, ajuda muito no HN)**
- [ ] Uma instância pública só leitura ou com limite de uso, com senha divulgada no post, ou um vídeo no lugar. Se for pública: modelo pago com limite de gasto baixo, ou 7B numa máquina que aguente fila.

**Benchmark (opcional, ótimo para o r/LocalLLaMA)**
- [ ] 3 rodadas do [benchmark](../benchmark/README.md) e o post preenchido a partir do [modelo](../benchmark/post-template.md).

## 2. Ordem dos posts

Um por dia, para conseguir responder tudo. Horários em Brasília.

| Dia | Onde | Texto | Quando |
|---|---|---|---|
| 1 (ter ou qua) | Hacker News (Show HN) | [show-hn.md](show-hn.md) | 9h–11h |
| 1 | LinkedIn | [linkedin.md](linkedin.md) | 8h–10h, antes do HN |
| 2 | r/LocalLLaMA | [reddit-localllama.md](reddit-localllama.md) | 10h–12h |
| 3 | TabNews | [tabnews.md](tabnews.md) | 9h–11h |
| 4 | r/selfhosted | [reddit-selfhosted.md](reddit-selfhosted.md) | 10h–12h (confira a regra do dia para projetos próprios) |
| 5 | r/java | [reddit-java.md](reddit-java.md) | 10h–12h |
| +7 a 14 dias | r/LocalLLaMA, LinkedIn, TabNews | post do benchmark | quando os números estiverem prontos |

Se o HN pegar, segure os outros um dia: responder lá vale mais.

## 3. No dia

- [ ] Fique disponível pelas 3 primeiras horas de cada post.
- [ ] Responda dúvidas técnicas com link para a linha do código ou o trecho do README.
- [ ] Anote cada bug relatado como issue na hora, com link para o comentário.
- [ ] Não peça votos nem estrelas a ninguém. Não poste o mesmo texto em vários subs no mesmo dia.
- [ ] Não discuta com crítica: agradeça, diga o que vai mudar ou por que não.

## 4. Depois

- [ ] Uma semana depois: um post curto com o que mudou por causa do feedback.
- [ ] Juntar as perguntas repetidas numa seção de perguntas frequentes no README.
- [ ] Revisar os PRs da comunidade em poucos dias: o primeiro PR de alguém define se ele volta.
