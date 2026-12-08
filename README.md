# Forja

Estúdio open source para montar agentes de IA: um modelo que lembra, usa ferramentas e passa trabalho para outros agentes. Você monta tudo na tela, acompanha cada passo no Playground e leva o agente para qualquer lugar como um arquivo YAML.

- **Modelos:** roda nos modelos abertos do seu Ollama, de graça. Também usa modelos pagos (OpenAI, Anthropic, Gemini, Groq, OpenRouter…) com a sua chave.
- **Ferramentas sem código:** o agente chama qualquer API HTTP, e você testa com dados reais antes de dar a ferramenta a ele.
- **Compatível com a OpenAI:** a Forja responde como a API da OpenAI, então qualquer app ou SDK feito para ela conversa com os seus agentes.

## Subir

Precisa só do Docker. O comando sobe tudo: Ollama, os modelos, a busca na web (SearXNG) e o Studio. No fim, ele mostra os endereços.

**No seu computador**

```bash
./forja.sh up        # Linux e macOS
forja up             # Windows (forja.cmd); abre o Docker Desktop e o navegador sozinho
```

O Studio abre em http://localhost:8080 e só esta máquina acessa, sem senha.

**Numa VPS**

```bash
git clone <este repositório> && cd forja
./forja.sh up                              # aberto na rede, com senha gerada
./forja.sh up --domain forja.seusite.com   # com HTTPS (o domínio já apontando para o IP da VPS)
```

Se o Docker não estiver instalado, o script instala. Numa VPS, o Studio sempre sobe com senha: o usuário é `forja` e a senha aparece no fim do `up` e no `./forja.sh status`.

O fim do `up` mostra:

```
  Forja no ar
  ─────────────────────────────────────────────────────────
  Studio (agentes)   http://203.0.113.10:8080/forja/
  Criar um agente    http://203.0.113.10:8080/forja/#/agent/new
  Playground         http://203.0.113.10:8080/forja/#/play
  Ferramentas        http://203.0.113.10:8080/forja/#/tools
  Modelos e chaves   http://203.0.113.10:8080/forja/#/models
  API OpenAI         http://203.0.113.10:8080/forja/v1
  Login              usuário: forja   senha: ••••••••••••
```

A primeira vez baixa uns 5 GB de modelos e leva alguns minutos. Nas próximas, sobe em segundos.

## Comandos

| Comando | O que faz |
|---|---|
| `up` | sobe tudo e mostra os endereços (`--gpu`, `--port 9090`, `--domain …`, `--local`, `--public`) |
| `status` | endereços, senha e o que está rodando |
| `logs` | acompanha os logs do Studio (`logs ollama` para os do Ollama) |
| `pull qwen2.5:14b` | baixa mais um modelo, que aparece na hora em Modelos e chaves |
| `password` | troca a senha |
| `update` | baixa a versão nova e sobe de novo, mantendo agentes, ferramentas e conversas |
| `down` | para tudo; nada se perde |

## O que vem pronto

Seis agentes de exemplo:

- **assistant:** assistente pessoal com memória, notas, tarefas e mensagens.
- **editor-in-chief:** chefe de uma equipe de escrita.
- **researcher:** pesquisa na web e devolve notas com fontes.
- **writer:** escreve textos a partir das notas.
- **reviewer:** confere um texto contra as notas.
- **weatherman:** dá o tempo usando uma ferramenta HTTP criada no Studio.

Também vem um fluxo (`write-a-post`) com aprovação humana no meio e casos de teste do Crivo.

Tudo o que você cria fica no volume `forja`: agentes, fluxos, ferramentas, chaves e histórico. Os modelos ficam no volume `ollama`.

## Configurar

O `.env` é criado no primeiro `up` a partir do [.env.example](.env.example). Os ajustes mais comuns:

- `FORJA_MODELS`: quais modelos baixar.
  - O padrão é `qwen2.5:7b` e `nomic-embed-text`.
  - Com mais memória, acrescente `qwen2.5:14b` (raciocina melhor) ou `gemma3:12b` (lê imagens).
- `OLLAMA_KEEP_ALIVE`: quanto tempo o modelo fica carregado na memória. O padrão é `24h`, para responder rápido.
- `FORJA_PASSWORD`, `FORJA_PORT`, `FORJA_DOMAIN`: senha, porta e domínio do HTTPS.

Requisitos: 8 GB de RAM para o modelo de 7B (16 GB para o de 14B) e 15 GB de disco. GPU é opcional; com placa NVIDIA, use `up --gpu`.

## Usar pela API

```python
from openai import OpenAI
client = OpenAI(base_url="http://localhost:8080/forja/v1", api_key="SUA_SENHA")  # sem senha: qualquer texto
r = client.chat.completions.create(model="assistant", user="cliente-42",
    messages=[{"role": "user", "content": "Oi! O que você sabe fazer?"}])
print(r.choices[0].message.content)
```

O `model` é o nome do agente, ou `flow:<nome>` para um fluxo. O `user` mantém a conversa daquela pessoa.

## Sem Docker

Precisa de Java 21 e de um Ollama rodando:

```bash
mvn -q install -DskipTests
cd examples/assistant && java -jar target/forja-example-assistant-*.jar
```

Licença: Apache-2.0.
