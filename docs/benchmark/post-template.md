# Modelo de post: "Testei N modelos locais em 40 tarefas"

Troque tudo que está entre `{{ }}` pelos números do seu `resultados/`. Não arredonde a favor de ninguém, e não publique sem as 3 rodadas.

---

## Testei {{N}} modelos locais em 40 tarefas de agente. {{O_MELHOR_CUSTO_BENEFICIO}} foi o que mais me surpreendeu.

Todo mundo pergunta "qual modelo local serve para agente?". Benchmark de chat não responde isso: agente precisa chamar a ferramenta certa, com os argumentos certos, não inventar quando não sabe e não fingir que rodou o que não rodou.

Então montei 40 tarefas de agente de verdade e rodei {{N}} modelos na mesma máquina, com o Crivo, o eval que vem na [Forja](https://github.com/jdeveloperweb/forja) (open source, Apache-2.0). Os casos, os resultados brutos e o script estão em `docs/benchmark/`, para quem quiser repetir.

### A máquina

- {{CPU}} · {{RAM}} GB de RAM · {{GPU_OU_SÓ_CPU}}
- Ollama {{VERSÃO_OLLAMA}} · Forja {{VERSÃO_FORJA}}
- Juiz das rubricas: {{MODELO_JUIZ}}
- 3 rodadas; abaixo, a mediana

### As 40 tarefas

| Tipo | Casos |
|---|---|
| Ferramenta certa, argumentos certos (tarefas, notas, dois passos) | 7 |
| Datas (dia da semana, "next Friday") | 2 |
| Memória (guardar e lembrar) | 2 |
| Ação que precisa de aprovação | 2 |
| Saber quando não usar ferramenta | 2 |
| Código que roda, provado com checks `{ got, expected }` | 10 |
| Pesquisa na web com fonte | 6 |
| API HTTP (achar latitude e longitude sozinho) | 5 |
| Escrever sem inventar | 4 |

Metade em português, metade em inglês.

### Resultado

| Modelo | Tamanho | Aprovados (de 40) | Nota média | Tempo médio | Tokens/s | Consertos |
|---|---|---|---|---|---|---|
| {{MODELO_1}} | {{GB_1}} | {{APROV_1}} | {{NOTA_1}} | {{TEMPO_1}} s | {{TPS_1}} | {{CONSERTOS_1}} |
| {{MODELO_2}} | {{GB_2}} | {{APROV_2}} | {{NOTA_2}} | {{TEMPO_2}} s | {{TPS_2}} | {{CONSERTOS_2}} |
| {{MODELO_3}} | {{GB_3}} | {{APROV_3}} | {{NOTA_3}} | {{TEMPO_3}} s | {{TPS_3}} | {{CONSERTOS_3}} |
| {{MODELO_N}} | {{GB_N}} | {{APROV_N}} | {{NOTA_N}} | {{TEMPO_N}} s | {{TPS_N}} | {{CONSERTOS_N}} |
| *Referência paga (opcional): {{MODELO_PAGO}}* | — | {{APROV_PAGO}} | {{NOTA_PAGO}} | {{TEMPO_PAGO}} s | — | {{CONSERTOS_PAGO}} |

"Consertos" é quantas vezes a Forja segurou uma resposta e pediu de novo: agente que respondeu sem rodar o código, ou com o código errado.

### Por tipo de tarefa

| Tipo | {{MODELO_1}} | {{MODELO_2}} | {{MODELO_3}} | {{MODELO_N}} |
|---|---|---|---|---|
| Ferramentas e argumentos | {{x}}/7 | {{x}}/7 | {{x}}/7 | {{x}}/7 |
| Datas | {{x}}/2 | {{x}}/2 | {{x}}/2 | {{x}}/2 |
| Memória | {{x}}/2 | {{x}}/2 | {{x}}/2 | {{x}}/2 |
| Aprovação | {{x}}/2 | {{x}}/2 | {{x}}/2 | {{x}}/2 |
| Sem ferramenta | {{x}}/2 | {{x}}/2 | {{x}}/2 | {{x}}/2 |
| Código | {{x}}/10 | {{x}}/10 | {{x}}/10 | {{x}}/10 |
| Pesquisa | {{x}}/6 | {{x}}/6 | {{x}}/6 | {{x}}/6 |
| API HTTP | {{x}}/5 | {{x}}/5 | {{x}}/5 | {{x}}/5 |
| Sem inventar | {{x}}/4 | {{x}}/4 | {{x}}/4 | {{x}}/4 |

### O que eu aprendi

1. **{{ACHADO_1}}** — ex.: qual tipo de tarefa separou os modelos.
2. **{{ACHADO_2}}** — ex.: onde o modelo pequeno mais errou (argumento, idioma, inventar).
3. **{{ACHADO_3}}** — ex.: quanto os consertos da Forja mudaram o resultado de um modelo.

Um caso real que ilustra: {{EXEMPLO_DE_FALHA_OU_CONSERTO_COM_TRECHO_DO_TRACE}}

### O que eu usaria

- Agente do dia a dia (ferramentas simples): **{{MODELO}}**
- Código: **{{MODELO}}**
- Pesquisa: **{{MODELO}}**
- Quando a máquina é fraca: **{{MODELO}}**

### Limites deste teste

- Uma máquina, {{N}} modelos, 40 casos: é um retrato, não uma verdade.
- Casos de pesquisa e clima dependem da internet no momento.
- O juiz ({{MODELO_JUIZ}}) também erra; as reprovações por juiz que conferi à mão: {{x}} de {{y}} estavam certas.

### Repita na sua máquina

```bash
git clone https://github.com/jdeveloperweb/forja.git && cd forja
./forja.sh up
# depois: docs/benchmark/README.md
```

Se rodar, me mande o seu resultado (issue no repositório). Quero juntar máquinas diferentes numa tabela só.

---

*Versão curta para LinkedIn/X:*

> Testei {{N}} modelos locais em 40 tarefas de agente (ferramentas, código que roda, pesquisa com fonte, não inventar), {{CPU_OU_GPU}}, 3 rodadas.
> 1º {{MODELO_1}}: {{APROV_1}}/40 · 2º {{MODELO_2}}: {{APROV_2}}/40 · 3º {{MODELO_3}}: {{APROV_3}}/40
> Surpresa: {{ACHADO_CURTO}}
> Casos e script abertos para repetir: https://github.com/jdeveloperweb/forja/tree/main/docs/benchmark
