# LinkedIn

**Rascunho. Não publicar antes de cumprir o [checklist](checklist.md).**

Dicas: anexe o GIF/vídeo do Playground (melhor que imagem) ou `docs/cover.png`. Link do repositório no primeiro comentário, não no texto (o LinkedIn entrega menos post com link). Poste terça a quinta, entre 8h e 10h. Responda os comentários na primeira hora.

---

Modelo de IA pequeno mente sobre o próprio trabalho.

Pedi para um agente rodando num modelo de 7B, numa VPS sem placa de vídeo, escrever e testar uma função que valida CPF. Ele respondeu: "rodei os testes e todos passaram". Não tinha rodado nada.

Prompt maior não resolveu. O que resolveu foi tirar a regra do prompt e colocar no código em volta do agente:

→ A resposta só vale depois que a ferramenta exigida rodou e passou. Se falhou, o erro real volta para ele tentar de novo.
→ Se ele escreve o código na resposta em vez de rodar, o sistema roda por ele.
→ O código prova a si mesmo com checks (valor obtido × valor esperado). Um errado e não passa.
→ Ação que mexe no mundo, como mandar mensagem, espera o sim de uma pessoa.
→ E um conjunto de testes por agente compara modelos com números, para escolher o menor que dá conta.

Juntei tudo isso na Forja, um estúdio open source de agentes de IA:

• roda com modelos locais (Ollama), no seu servidor, ou com modelos pagos usando a sua chave;
• agentes em YAML, versionados no git;
• fala a API da OpenAI e da Anthropic, então qualquer sistema chama um agente mudando só a URL;
• feita em Java 21 com Spring AI: para time Java, é uma dependência, não mais um serviço Python para manter;
• sobe com um comando, já com HTTPS e senha.

Ainda não é mágica: na CPU, o 7B é lento e erra. A diferença é que você fica sabendo do erro, em vez de receber um sucesso falso.

É Apache-2.0. Se você trabalha com IA em empresa que não pode mandar dados para fora, ou com Java/Spring, quero ouvir o que faltaria para você usar.

Link nos comentários.

#IA #AgentesDeIA #OpenSource #Java #SpringAI #Ollama #LLM

---

**Primeiro comentário:**

Código, instalação e exemplos: https://github.com/jdeveloperweb/forja
Primeiras issues para quem quer contribuir: https://github.com/jdeveloperweb/forja/blob/main/docs/good-first-issues.md
