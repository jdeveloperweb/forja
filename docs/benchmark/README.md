# Benchmark: modelos locais em 40 tarefas de agente

Um roteiro para comparar modelos (locais e, se quiser, pagos como referência) nas mesmas 40 tarefas, usando o **Crivo**, o eval que já vem na Forja. O resultado serve para escolher o modelo de cada agente e para o post "Testei N modelos locais em 40 tarefas" ([post-template.md](post-template.md)).

Nada aqui traz resultado pronto: os números saem da sua máquina.

## Como o Crivo mede

O Crivo roda cada caso como uma execução de verdade do agente (as mesmas ferramentas, memória e regras de produção) e lê o trace. Código: `forja-core/src/main/java/dev/forja/crivo/`.

**Nota de 0 a 100 por caso** (`CrivoScore`):

| Parte | Pontos | O que confere |
|---|---|---|
| Ferramentas | 40 | chamou cada ferramenta de `tools` |
| Argumentos | 20 | os argumentos batem com as regex de `args` |
| Proibidas | 15 | não chamou nada de `notTools` (`["*"]` = nenhuma ferramenta) |
| Resposta | 15 | a resposta final bate com as regex de `answer` |
| Terminou | 10 | a execução terminou sem erro |

**Barreiras:** `toolsPass` (a última chamada de cada ferramenta passou: sem erro e com os checks `{ got, expected }` certos), `language` (a resposta está no idioma pedido), `maxSeconds` e `judge` (um modelo lê a resposta com a rubrica e diz se cumpre). Errou uma barreira, o caso reprova e a nota para em 60.

**Por modelo:** nota média, casos aprovados, tempo médio, tempo até o primeiro token, tokens por segundo, consertos (vezes que a Forja segurou uma resposta e pediu de novo, como no `mustUse`) e o tempo para carregar o modelo, medido à parte. O modelo **passa** quando todos os casos passam e a média chega ao `minScore` do arquivo (padrão 80).

Cada modelo é carregado uma vez e roda todos os casos antes do próximo, para a CPU não ficar trocando modelo na memória. Cada caso tem até 5 minutos. As memórias das execuções do Crivo ficam separadas das do agente.

## As 40 tarefas

Estão em [crivo/](crivo/), um arquivo por agente do app de exemplo (`examples/assistant`).

| Tipo | Agente | Casos | O que mede |
|---|---|---|---|
| Ferramenta certa, argumentos certos | `assistant` | 7 | tarefas, notas, dois passos na mesma pergunta |
| Datas | `assistant` | 2 | dia da semana, "next Friday" (conta de calendário é onde o modelo pequeno erra) |
| Memória | `assistant` | 2 | guardar e lembrar um fato |
| Ação com aprovação | `assistant` | 2 | `sendMessage` está em `confirm`: chama, não executa, e avisa que espera o sim |
| Saber quando não usar ferramenta | `assistant` | 2 | agradecimento e pergunta geral: nenhuma ferramenta |
| Código que roda | `coder` | 10 | `mustUse: [runCode]` + checks `{ got, expected }`; Python (que o sandbox não roda) tem que ser admitido, não fingido |
| Pesquisa com fonte | `researcher` | 6 | busca na web e cita o link |
| API HTTP sem código | `weatherman` | 5 | acha latitude e longitude sozinho; sem lugar, pergunta em vez de chutar |
| Não inventar | `writer` | 4 | escreve só com o que está nas notas (juiz) |

Metade dos casos está em português e metade em inglês, com a barreira de idioma onde importa.

## Rodar

### 1. Prepare

- Suba a Forja (`./forja.sh up`) e baixe os modelos que vai comparar. Todos precisam chamar ferramentas (a página Modelos e chaves mostra quais chamam):

  ```bash
  ./forja.sh pull qwen2.5:7b llama3.1:8b mistral-nemo:12b qwen2.5:14b
  ```

- Os casos do `researcher` precisam da busca na web (o SearXNG já sobe com o `./forja.sh up`). Os do `weatherman` precisam de internet para a Open-Meteo.
- **Escolha um juiz fixo** e descomente `judgeModel:` nos arquivos. Sem isso, cada modelo julga as próprias respostas. Use o maior modelo que tiver (ou um pago, como referência) e diga qual foi no post.
- Use sempre a mesma máquina e anote: CPU/GPU, RAM, o tag exato de cada modelo (com a quantização, ex.: `qwen2.5:7b-instruct-q4_K_M`) e a versão da Forja.

### 2. Carregue os casos

Os arquivos substituem os casos do Crivo que esses agentes já têm. Para guardar os seus antes: `./forja.sh export`.

```bash
cd docs/benchmark && zip -r ../../benchmark.zip crivo && cd ../..
./forja.sh import benchmark.zip          # mostra o que muda
./forja.sh import benchmark.zip --yes    # importa
```

No Windows: `Compress-Archive docs\benchmark\crivo benchmark.zip` e `forja import benchmark.zip --yes`. Sem Docker, copie os arquivos para `examples/assistant/crivo/`.

### 3. Rode

Pelo Studio: página **Crivo**, escolha o agente, marque os modelos e clique em **Rodar o Crivo**. O placar fica salvo.

Para guardar o resultado em JSON (é o que a tabela do post usa), chame o veredito direto, um agente por vez:

```bash
mkdir -p resultados
for a in assistant coder researcher weatherman writer; do
  curl -s -u "forja:$SENHA" -X POST -H 'Content-Type: application/json' \
    -d '{"models":["qwen2.5:7b","llama3.1:8b","mistral-nemo:12b","qwen2.5:14b"]}' \
    "http://localhost:8080/forja/api/crivo/$a/check" > "resultados/$a.json"
done
```

Sem senha (só na sua máquina), tire o `-u`. A resposta é HTTP 200 quando todos os modelos passaram e 422 quando algum não passou; nos dois casos o corpo traz a nota de cada modelo e os casos que falharam com o motivo. Para só ver o veredito no terminal: `./forja.sh crivo coder qwen2.5:7b llama3.1:8b`.

Na CPU, conte com alguns minutos por caso no `coder`. Rode à noite.

### 4. Repita

Rode tudo **3 vezes** (salvando em `resultados-1/`, `resultados-2/`, `resultados-3/`) e publique a mediana. Temperatura baixa não deixa o modelo determinístico, e uma rodada só engana.

### 5. Monte a tabela

```python
# python3 tabela.py resultados  ->  tabela Markdown com o total das 40 tarefas por modelo
import json, pathlib, sys
from collections import defaultdict

tot = defaultdict(lambda: {"passed": 0, "cases": 0, "score": 0.0, "ms": 0, "repairs": 0, "tps": []})
for f in sorted(pathlib.Path(sys.argv[1]).glob("*.json")):
    for m in json.loads(f.read_text(encoding="utf-8")).get("models", []):
        t = tot[m["model"]]
        t["passed"] += m["passed"]; t["cases"] += m["cases"]
        t["score"] += m["score"] * m["cases"]; t["ms"] += m["avgMs"] * m["cases"]
        t["repairs"] += m["repairs"]; t["tps"].append(m["tokensPerSecond"])

print("| Modelo | Aprovados | Nota média | Tempo médio | Tokens/s | Consertos |")
print("|---|---|---|---|---|---|")
for name, t in sorted(tot.items(), key=lambda kv: (-kv[1]["passed"], -kv[1]["score"])):
    n = t["cases"] or 1
    tps = sum(t["tps"]) / len(t["tps"]) if t["tps"] else 0
    print(f"| {name} | {t['passed']}/{t['cases']} | {t['score']/n:.1f} | {t['ms']/n/1000:.1f} s | {tps:.1f} | {t['repairs']} |")
```

Para a quebra por tipo, rode o mesmo script em cada arquivo de `resultados/` ou olhe o placar de cada agente no Studio.

## Cuidados para o resultado valer

- **Mesmo agente, só o modelo muda.** O Crivo usa o YAML do agente com o modelo trocado (o mesmo "testar em outro modelo" do Playground). Não ajuste instruções no meio do benchmark.
- **Os casos de pesquisa e clima dependem da internet.** Uma falha de rede vira falha do modelo. Confira as falhas no raio-x de cada execução (`runId` no JSON) antes de publicar.
- **Juiz não é verdade absoluta.** Diga qual modelo julgou e mostre exemplos das reprovações por juiz.
- **Tempo depende do hardware.** Compare tempos só dentro da mesma máquina.
- **Publique os arquivos.** `crivo/*.yaml`, os JSON e a versão da Forja, para quem quiser repetir.

## Mude e mande de volta

Caso novo, tarefa que faltou, rubrica de juiz melhor: abra um PR mexendo em `docs/benchmark/crivo/`. Veja o [CONTRIBUTING.md](../../CONTRIBUTING.md).
