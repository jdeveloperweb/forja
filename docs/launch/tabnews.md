# TabNews

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: o TabNews valoriza conteúdo técnico e honesto; post que é só divulgação perde TabCoins. O artigo abaixo conta o problema e as soluções com código, e o projeto aparece como consequência. Fonte do link: o repositório.

---

**Título:**

```
Como fiz agentes de IA com modelo de 7B pararem de inventar resultado (e abri o código)
```

**Corpo:**

Passei os últimos meses montando agentes de IA que rodam em modelos pequenos, de 7 bilhões de parâmetros, numa VPS sem placa de vídeo. Modelo local é de graça e os dados não saem do servidor, o que importa muito para empresa brasileira com LGPD no pé. Mas tem um problema que nenhum tutorial de "agente em 10 minutos" mostra: **modelo pequeno mente sobre o próprio trabalho**.

Neste texto eu conto o que deu errado, o que resolveu, e onde ficou o código: virou a [Forja](https://github.com/jdeveloperweb/forja), um estúdio open source de agentes (Apache-2.0), feito em Java 21 com Spring AI.

## Primeiro, o que é um agente

Um modelo de chat só escreve texto. Um agente recebe um objetivo e trabalha num laço: pensa no que precisa, usa uma ferramenta, lê o que voltou e dá outra volta até ter a resposta.

```
você: "Quanto é 250 dólares em reais?"
  pensa    → preciso da cotação de hoje
  age      → convertCurrency(250, "USD")
  observa  → { amount: 1423.22, currency: "BRL" }
resposta:  "250 dólares dão cerca de R$ 1.423,22 hoje."
```

O modelo decide cada passo. O código em volta roda as ferramentas, guarda a memória e decide quando a resposta vale.

## O problema: "rodei e deu certo"

Pedi para um agente programador escrever e testar uma função que valida CPF. Ele respondeu, todo confiante: "rodei os testes e todos passaram". Fui ver o histórico da execução: ele não tinha chamado a ferramenta de rodar código nenhuma vez.

Variações que apareceram depois:

- chama a ferramenta, recebe um erro, e responde como se tivesse funcionado;
- escreve o código na resposta, em vez de mandar para a ferramenta, e diz que testou;
- o código roda, mas dá a resposta errada (CPF inválido passando como válido);
- recebe "responda no idioma do usuário" e responde em inglês para uma pergunta em português.

Prompt maior não resolveu. O que resolveu foi tirar essas regras do prompt e colocar no laço.

## 1. A resposta só vale depois que a ferramenta passou

No YAML do agente:

```yaml
name: coder
models:
  chat: qwen2.5:7b
tools: [code-runner]
options:
  temperature: 0.1
  mustUse: [runCode]   # a resposta só vale depois de um runCode que passou
```

Com `mustUse`, a Forja segura o texto do agente até a **última** chamada da ferramenta exigida ter passado. Se não chamou, ou se a última chamada falhou, o agente é chamado de novo com o erro real, até 3 vezes. Depois disso a execução falha. Melhor "não consegui" do que um "deu certo" falso.

## 2. Se ele escreveu o código sem rodar, a Forja roda

Muitas vezes o modelo pequeno entende a tarefa, escreve o código certo, mas cola na resposta em vez de chamar a ferramenta. Em vez de só recusar, a Forja pega esse código e roda ela mesma. Passou: a resposta vale. Falhou: o erro volta para o agente corrigir. Tudo aparece no trace.

Num teste meu, na CPU, o agente programador com o 7B foi de três recusas em 7 minutos para uma resposta aceita em 82 segundos.

## 3. "Rodou" não é "está certo": checks com got e expected

Código que roda sem erro ainda pode estar errado. Então o código prova a si mesmo:

```ts
function isCpf(cpf: string): boolean { /* ... */ }

return [
  { case: "válido",      got: isCpf("111.444.777-35"), expected: true },
  { case: "tudo igual",  got: isCpf("111.111.111-11"), expected: false },
  { case: "curto",       got: isCpf("123"),            expected: false },
];
```

A ferramenta compara cada `got` com o `expected` (1 e 1.0 são iguais, objeto em outra ordem também). Um check errado e a chamada falha, e o `mustUse` não deixa a resposta sair. O agente não consegue entregar código que roda mas responde errado, a não ser que ele também erre o `expected`. Por isso as instruções dizem: corrija o código, nunca o valor esperado.

## 4. Ação que mexe no mundo espera o seu sim

```yaml
tools: [notes, tasks, messages]
confirm: [sendMessage]
```

Quando o agente chama `sendMessage`, a ferramenta não roda. Ele recebe "ainda não foi feito: precisa da aprovação do usuário" e avisa o que vai fazer. A ação só acontece depois do sim no Studio ou pela API. Em fluxos, a execução espera a aprovação por até 24 horas.

## 5. Dizer o idioma pelo nome

"Responda no idioma do usuário" é ignorado pelo 7B quando as instruções estão em inglês. O que funciona: detectar o idioma da mensagem e escrever no prompt "The user writes in Brazilian Portuguese". Uma linha de código, diferença enorme.

## Como saber se melhorou: testes de agente

Cada ajuste acima eu só sabia se tinha funcionado testando muitas vezes. Isso virou o **Crivo**, os evals da Forja. Um arquivo YAML por agente:

```yaml
judgeModel: qwen2.5:14b
minScore: 80
cases:
  - id: cpf
    input: faz uma função que valida CPF
    expect:
      tools: [runCode]
      toolsPass: true        # a última chamada do runCode passou
      language: pt-BR        # respondeu em português
      maxSeconds: 120
      judge: A resposta tem código TypeScript e diz quais checks passaram.
```

O Crivo roda cada caso como uma execução de verdade, dá nota (ferramentas certas, argumentos, resposta, terminou sem erro) e aplica as barreiras. Você escolhe vários modelos e ele ranqueia: nota, casos aprovados, tempo, tokens por segundo e quantas vezes a Forja teve que consertar o agente. Dá para usar no CI: `POST /forja/api/crivo/coder/check` devolve 200 ou 422.

É assim que escolho o menor modelo que dá conta de cada agente, em vez de palpite.

## O resto da Forja

- **Studio web** para montar o agente e um Playground que mostra cada passo ao vivo: o que lembrou, qual modelo pensou, qual ferramenta chamou, o que voltou, tempo, tokens e custo.
- **Ferramentas** sem código (qualquer API HTTP), em TypeScript num sandbox (GraalJS), ou em Java: uma classe `@Toolset` vira ferramenta.
- **Agentes em YAML**, que vão para o git. Exportar um agente gera um projeto que roda sozinho, com Dockerfile.
- **API compatível com OpenAI e Anthropic**: qualquer SDK, o n8n ou o Open WebUI chamam um agente mudando só a URL. O nome do agente é o modelo.
- **Embutível em Spring Boot**: para quem já tem um backend Java, a Forja é uma dependência, não mais um serviço Python para manter.
- **Um comando**: `./forja.sh up` sobe Ollama, modelos, busca na web (SearXNG) e o Studio. Numa VPS, `--domain` já dá HTTPS e senha.

## O que ainda não resolve

- Na CPU, uma tarefa de código com 7B leva minutos por tentativa.
- O 7B ainda erra lógica com frequência. A diferença é que você fica sabendo: "não aceito, olha o erro" em vez de um sucesso falso.
- O juiz do Crivo também é um modelo, e também erra. Por isso ele é uma barreira entre várias, e as outras não dependem de modelo.

## O que vem

Estou terminando: perfis por modelo, modelos de tarefa ao criar agente, o Crivo recomendando o modelo, escada de modelos (tenta o local e sobe para o maior só se falhar), limites de tempo e de gasto por agente, saída em JSON com schema, versões de agente, gatilhos por agendamento e webhook, painel de saúde com métricas Prometheus e importar agentes de uma URL do GitHub. Está tudo no [ROADMAP.md](https://github.com/jdeveloperweb/forja/blob/main/ROADMAP.md).

## Quer ajudar?

O código está em https://github.com/jdeveloperweb/forja. Tem uma lista de [primeiras issues](https://github.com/jdeveloperweb/forja/blob/main/docs/good-first-issues.md) pequenas, de ensinar o relógio a entender "próxima sexta" a ferramentas de CNPJ e CEP. E se você testar com outro modelo local, me conta o resultado: estou montando um comparativo de modelos em 40 tarefas de agente.
