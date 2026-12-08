// Languages of the Studio. The code is written in English; every text on screen goes through t().
// Brazilian Portuguese is the default; English is one click away. To add a language, add a
// dictionary below with the same keys (exact strings) and patterns (strings with values in them).

const KEY = "forja.lang";
export const LANGS = { pt: "PT", en: "EN" };
export let lang = (typeof localStorage !== "undefined" && localStorage.getItem(KEY)) || "pt";

export function setLang(l) {
	lang = LANGS[l] ? l : "pt";
	localStorage.setItem(KEY, lang);
	document.documentElement.lang = lang === "pt" ? "pt-BR" : "en";
}

const PT = {
	"Publish this post?": "Publicar este post?",
	"no changes": "nenhuma mudança",
	"Loading the history…": "Carregando o histórico…",
	"Approved.": "Aprovado.",
	"Stopped here.": "Parou aqui.",
	"Answered.": "Já respondido.",
	"The run did not finish.": "A execução não terminou.",
	"This run is still going: following it": "Esta execução ainda está rodando: acompanhando de novo",
	"running now": "rodando agora",
	"not finished": "não terminou",
	// shell
	"Workbench": "Bancada", "Playground": "Playground", "Crivo": "Crivo", "Metrics": "Métricas", "Memory": "Memória",
	"Knowledge": "Conhecimento", "Models": "Modelos", "Data": "Dados", "Ollama unreachable": "Ollama fora do ar",
	"connecting…": "conectando…", "The Studio API is not answering: ": "A API do Studio não responde: ",
	// common
	"Save": "Salvar", "Saved": "Salvo", "saved": "salvo", "unsaved": "não salvo", "Edit": "Editar", "Delete": "Excluir",
	"Remove": "Remover", "Add": "Adicionar", "Search": "Buscar", "Clear": "Limpar", "Run": "Rodar", "Stop": "Parar",
	"Test": "Testar", "Settings": "Ajustes", "YAML": "YAML", "Name": "Nome", "What it does": "O que faz",
	"Approve": "Aprovar", "Decline": "Recusar", "Forget": "Esquecer", "New agent": "Novo agente", "New flow": "Novo fluxo",
	"Agents": "Agentes", "Agent": "Agente", "Model": "Modelo", "Tools": "Ferramentas", "Team": "Equipe", "Status": "Situação",
	"Create an agent first.": "Crie um agente primeiro.", "All agents": "Todos os agentes", "Drag to the next step": "Arraste até o próximo passo",
	// home
	"Your agents, on your hardware": "Seus agentes, na sua máquina",
	"Drag a model, memory and tools onto an agent, test it, and see every step it takes. Chain agents into flows. Everything runs on the open-weight models of your own Ollama.":
		"Arraste um modelo, memória e ferramentas para um agente, teste e veja cada passo que ele dá. Encadeie agentes em fluxos. Tudo roda nos modelos open-weight do seu próprio Ollama.",
	"No description yet.": "Ainda sem descrição.", "Try it": "Testar", "Run it": "Rodar",
	"Start from a template, step by step.": "Comece de um modelo pronto, passo a passo.",
	"Wire agents one after the other, side by side, with you in the loop.": "Ligue agentes um depois do outro, lado a lado, com você no meio.",
	"✓ you": "✓ você",
	// agent builder
	"Purpose": "Propósito", "Brain": "Cérebro", "Personal assistant": "Assistente pessoal", "Researcher": "Pesquisador", "Writer": "Redator",
	"Support agent": "Atendimento", "Blank": "Em branco",
	"What is this agent for? Pick a template or write its instructions in the panel on the right.": "Para que serve este agente? Escolha um modelo pronto ou escreva as instruções no painel à direita.",
	"Drag a model onto the bench. The first one with tools becomes the brain (chat). Add a small one as router and a big one for reasoning: hard questions go up, easy ones stay fast. A vision model becomes the agent's eyes.":
		"Arraste um modelo para a bancada. O primeiro com ferramentas vira o cérebro (chat). Ponha um pequeno como roteador e um grande para raciocínio: pergunta difícil sobe, pergunta fácil fica rápida. Um modelo de visão vira os olhos do agente.",
	"Short-term memory keeps the last turns of the conversation. Long-term memory lets the agent save facts with remember and recall them later, even in a new conversation.":
		"A memória curta guarda os últimos turnos da conversa. A memória longa deixa o agente salvar fatos com remember e lembrar deles depois, mesmo numa conversa nova.",
	"Drag toolsets your app provides, or an MCP server. Mark the tools that act on the world as needing your approval.":
		"Arraste as ferramentas que seu app oferece, ou um servidor MCP. Marque as que agem no mundo para pedirem sua aprovação.",
	"Attach a knowledge base: the agent gets a search tool over your documents. Create bases in Knowledge.":
		"Ligue uma base de conhecimento: o agente ganha uma ferramenta de busca nos seus documentos. Crie bases em Conhecimento.",
	"Drag other agents here: they become teammates this agent can delegate to. Each runs with its own model and tools.":
		"Arraste outros agentes para cá: eles viram colegas para quem este agente delega. Cada um roda com seu próprio modelo e ferramentas.",
	"Save, then try it in the Playground: you will see every step light up on this same bench.":
		"Salve e teste no Playground: cada passo acende nesta mesma bancada.",
	"brain · chat": "cérebro · chat", "not installed": "não instalado", "short-term memory": "memória curta", "long-term memory": "memória longa",
	"The conversation, compacted to a window.": "A conversa, compactada numa janela.", "not in this app": "não existe neste app",
	"knowledge base": "base de conhecimento", "missing agent": "agente não encontrado", "toolset": "ferramentas", "teammate": "colega",
	"agent": "agente", "reasoning": "raciocínio", "vision": "visão",
	"Drag blocks from the left onto the bench": "Arraste os blocos da esquerda para a bancada", "Back to the workbench": "Voltar à bancada",
	"Describe what it does →": "Descreva o que ele faz →", "Drag onto the bench, or tap to add": "Arraste para a bancada, ou toque para adicionar",
	"Start from nothing": "Começar do zero", "Installed models": "Modelos instalados", "No models: run ollama pull qwen2.5:7b": "Nenhum modelo: rode ollama pull qwen2.5:7b",
	"Long-term memory": "Memória longa", "remember and recall facts across conversations": "lembra fatos entre conversas",
	"Short-term memory is always on: tune its window on the bench.": "A memória curta está sempre ligada: ajuste a janela na bancada.",
	"Toolsets in this app": "Ferramentas deste app", "MCP server": "Servidor MCP", "connect any MCP server (stdio or HTTP)": "conecte qualquer servidor MCP (stdio ou HTTP)",
	"No knowledge base yet.": "Nenhuma base ainda.", "Create a base": "Criar uma base", "Create another agent first.": "Crie outro agente primeiro.",
	"Open in Playground": "Abrir no Playground", "Run the Crivo": "Rodar o Crivo", "lines: that is the whole agent.": "linhas: este é o agente inteiro.",
	"Instructions": "Instruções", "Generation": "Geração", "Temperature": "Temperatura", "Low is better for tools.": "Baixa é melhor para ferramentas.",
	"Context window": "Janela de contexto", "Keep it equal for agents sharing a model: Ollama reloads the model when it changes.":
		"Mantenha igual entre agentes que dividem um modelo: o Ollama recarrega o modelo quando ela muda.",
	"Max steps": "Máximo de passos", "Model calls per answer before it must reply.": "Chamadas ao modelo por resposta antes de ele ter que responder.",
	"Role": "Papel", "Drives the loop and calls the tools. Needs native tool calling.": "Conduz o ciclo e chama as ferramentas. Precisa de tool calling nativo.",
	"Reads each request first and sends only the hard ones to the reasoning model. Use a small, fast one.":
		"Lê cada pedido antes e manda só os difíceis para o modelo de raciocínio. Use um pequeno e rápido.",
	"Only used when the router says HARD. Can be big and slow.": "Só entra quando o roteador diz HARD. Pode ser grande e lento.",
	"The agent's eyes: it does not need tools, the chat model calls it through lookAtImage.": "Os olhos do agente: não precisa de ferramentas, o modelo de chat o chama por lookAtImage.",
	"Turns memories and documents into vectors for search by meaning.": "Transforma memórias e documentos em vetores para busca por significado.",
	"Short-term window (turns)": "Janela curta (turnos)", "Older turns are compacted away, so small context windows stay small.": "Turnos antigos são compactados, então janelas pequenas continuam pequenas.",
	"Facts recalled before each answer": "Fatos lembrados antes de cada resposta", "See what it remembers": "Ver o que ele lembra",
	"Tools · tick the ones that need your approval": "Ferramentas · marque as que precisam da sua aprovação", "Remove toolset": "Remover ferramentas",
	"Transport": "Transporte", "Command": "Comando", "Arguments (space separated)": "Argumentos (separados por espaço)", "URL": "URL",
	"Streamable HTTP endpoint": "Endpoint HTTP com streaming", "Only these tools (optional)": "Só estas ferramentas (opcional)",
	"Small models choose better among few tools.": "Modelo pequeno escolhe melhor entre poucas ferramentas.", "This base is empty.": "Esta base está vazia.",
	"The agent gets searchKnowledge and decides when to use it.": "O agente ganha searchKnowledge e decide quando usar.", "Open the base": "Abrir a base",
	"Open teammate": "Abrir colega",
	"Replace the instructions of this agent with the template? Its tools, memory and team stay.": "Trocar as instruções deste agente pelas do modelo pronto? As ferramentas, a memória e o time continuam.",
	// flow builder
	"you approve": "você aprova", "side by side": "lado a lado", "You approve": "Você aprova", "Side by side": "Lado a lado",
	"Drag agents here, then pull a wire from one step's right dot to the next": "Arraste agentes para cá e puxe um fio do ponto direito de um passo até o próximo",
	"Steps run left to right along the wires. {{input}} is what you send, {{previous}} the last answer.": "Os passos rodam da esquerda para a direita, pelos fios. {{input}} é o que você envia, {{previous}} a última resposta.",
	"Does this look right?": "Está certo assim?", "Each agent runs with its own model, tools and a fresh conversation.": "Cada agente roda com seu modelo, suas ferramentas e uma conversa nova.",
	"Control": "Controle", "the flow waits for your yes": "o fluxo espera o seu sim", "several agents at once, answers joined": "vários agentes de uma vez, respostas juntas",
	"Step id": "Id do passo", "Agents running side by side": "Agentes rodando lado a lado", "Question": "Pergunta",
	"You see the previous answer and approve, or stop the flow with a note.": "Você vê a resposta anterior e aprova, ou para o fluxo com um recado.",
	"Empty: the previous answer goes in as is.": "Vazio: a resposta anterior entra como está.", "What this step receives": "O que este passo recebe",
	"Remove step": "Remover passo",
	// playground
	"Talk to an agent, watch it work": "Converse com um agente e veja ele trabalhar",
	"Every model call, tool and hand-off lights up on the bench as it happens, with the time and tokens it cost.": "Cada chamada de modelo, ferramenta e repasse acende na bancada na hora, com o tempo e os tokens que custou.",
	"Talk to it": "Conversar", "No flows yet. ": "Nenhum fluxo ainda. ", "Build one": "Monte um", "flow": "fluxo",
	"Say something. Every step it takes shows up here and lights up on the bench.": "Diga algo. Cada passo aparece aqui e acende na bancada.",
	"What should the flow work on?": "Sobre o que o fluxo deve trabalhar?", "Send (Enter)": "Enviar (Enter)",
	"Attach an image (add a vision model to the agent to use it)": "Anexar imagem (ponha um modelo de visão no agente para usar)",
	"Start over: the agent forgets this conversation (long-term memories stay)": "Recomeçar: o agente esquece esta conversa (a memória longa fica)",
	"New conversation": "Nova conversa", "idle": "parado", "running": "rodando", "thinking…": "pensando…", "steps": "passos",
	"The run failed.": "A execução falhou.", "(no answer)": "(sem resposta)", "Stopped.": "Interrompido.",
	"The stream ended before the run finished.": "A conexão terminou antes da execução acabar.", "A note for the next step (optional)": "Um recado para o próximo passo (opcional)",
	"Stop here": "Parar aqui", "Continue?": "Continuar?",
	// trace
	"No steps recorded.": "Nenhum passo registrado.", "waiting for your approval: ": "esperando sua aprovação: ", "waiting for your approval at ": "esperando sua aprovação em ",
	"repaired ": "consertado ", "approved": "aprovado", "rejected": "recusado", "total ": "total ", "first word ": "primeira palavra ", " tokens": " tokens", " tool calls": " chamadas de ferramenta", " repairs": " consertos",
	// metrics
	"Last 24 h": "Últimas 24 h", "Last 7 days": "Últimos 7 dias", "Last 30 days": "Últimos 30 dias",
	"Speed on a CPU is about two numbers: how long until the first word (people feel this), and tokens per second (how long the rest takes). Repairs count the times Forja fixed a malformed tool call from the model.":
		"Velocidade em CPU são dois números: quanto demora a primeira palavra (é o que a pessoa sente) e tokens por segundo (quanto demora o resto). Consertos contam as vezes que o Forja arrumou uma chamada de ferramenta malformada do modelo.",
	"runs": "execuções", "finished well": "terminaram bem", "first word": "primeira palavra", "No runs yet. ": "Nenhuma execução ainda. ",
	"Try an agent in the Playground": "Teste um agente no Playground", "Runs": "Execuções", "Failed": "Falhas", "First word": "Primeira palavra",
	"Tok/s": "Tok/s", "Tools / run": "Ferramentas / execução", "Tool errors": "Erros de ferramenta", "Repairs / run": "Consertos / execução",
	"Recent runs": "Execuções recentes", "When": "Quando", "Asked": "Pedido", "Took": "Levou", "completed": "concluída", "failed": "falhou",
	// memory
	"A fact the agent should know, e.g. I take my coffee black": "Um fato que o agente deve saber, ex.: tomo café sem açúcar",
	"Long-term memory is a list of facts the agent saved with remember. Before each answer, the closest ones are recalled and given to the model. Edit or remove anything here: it is just rows in SQLite.":
		"A memória longa é uma lista de fatos que o agente salvou com remember. Antes de cada resposta, os mais próximos são lembrados e entregues ao modelo. Edite ou apague à vontade: são só linhas no SQLite.",
	"Forget all": "Esquecer tudo", "added in the Studio": "adicionado no Studio",
	// knowledge
	"Drop text files here": "Solte arquivos de texto aqui", " or click to choose. Markdown, text, CSV, JSON…": " ou clique para escolher. Markdown, texto, CSV, JSON…",
	"…or paste a text here": "…ou cole um texto aqui", "document name": "nome do documento", "Ask the base something, the way an agent would": "Pergunte algo à base, como um agente faria",
	"New base": "Nova base", "Add text": "Adicionar texto", "Try a search": "Teste uma busca", "Documents": "Documentos",
	"No knowledge bases yet. Name one above and drop your documents in.": "Nenhuma base ainda. Dê um nome lá em cima e solte seus documentos.",
	"Empty. Drop a file to start.": "Vazia. Solte um arquivo para começar.", "Nothing close enough.": "Nada parecido o bastante.",
	// crivo
	"The Crivo is a sieve: the same test cases, run against each model you pick, scored on whether it called the right tools with the right arguments and answered what was expected. Use it to choose the smallest model that does the job.":
		"O Crivo é uma peneira: os mesmos casos de teste rodam em cada modelo que você escolher, com nota para quem chamou as ferramentas certas, com os argumentos certos, e respondeu o esperado. Use para escolher o menor modelo que dá conta.",
	"Models to put through": "Modelos para passar no crivo", "No installed model supports tools.": "Nenhum modelo instalado usa ferramentas.",
	"Each model is loaded in turn: on a CPU server the first case of a model includes its load time, reported separately.": "Cada modelo é carregado na sua vez: em servidor sem GPU, o primeiro caso inclui o tempo de carga, mostrado à parte.",
	"Test cases (YAML)": "Casos de teste (YAML)", "Save cases": "Salvar casos", "Leaderboard": "Ranking", "No results yet.": "Nenhum resultado ainda.",
	"Pick at least one model": "Escolha pelo menos um modelo", "Score": "Nota", "Passed": "Passou", "Avg": "Média", "Repairs": "Consertos", "Case": "Caso", "Notes": "Notas",
	"expect: tools, notTools (\"*\" = none), args (regex), answer (regex)": "expect: tools, notTools (\"*\" = nenhuma), args (regex), answer (regex)",
	// models
	"On a server without a GPU, size decides speed: 3B answers in a blink but trips on tools, 7–8B is the sweet spot for an agent, 14B reasons better at a third of the speed. Mix them: a small router, a 7B brain, a big model only for hard questions.":
		"Em servidor sem GPU, o tamanho decide a velocidade: 3B responde num piscar mas tropeça nas ferramentas, 7–8B é o ponto certo para um agente, 14B raciocina melhor a um terço da velocidade. Misture: um roteador pequeno, um cérebro 7B e um modelo grande só para as perguntas difíceis.",
	"Size": "Tamanho", "Params": "Parâmetros", "Quant": "Quant.", "Can": "Sabe", "In memory": "Na memória", "Used by": "Usado por", "loaded": "carregado",
	"Install more with ": "Instale mais com ", ". Models that can use tools are the ones that can be an agent's brain.": ". Só modelos que usam ferramentas podem ser o cérebro de um agente.",
	// data
	"Everything Forja keeps lives in one SQLite file (data/forja.db) next to your app. Agents and flows are YAML files you can commit. Clear what you do not need.":
		"Tudo que o Forja guarda fica num arquivo SQLite (data/forja.db) ao lado do seu app. Agentes e fluxos são arquivos YAML que você pode versionar. Limpe o que não precisar.",
	"Run history": "Histórico de execuções", "Every run with its full trace: feeds Metrics.": "Cada execução com o rastro completo: alimenta as Métricas.",
	"Long-term memories": "Memórias longas", "Facts agents saved with remember.": "Fatos que os agentes salvaram com remember.",
	"Documents and their chunks.": "Documentos e seus trechos.", "Crivo results": "Resultados do Crivo", "Scores of past test runs.": "Notas dos testes anteriores.",
	"all knowledge bases": "todas as bases de conhecimento", "for every agent": "de todos os agentes",
	// redesign
	" queue, loading and reading the prompt": " fila, carregamento e leitura do prompt",
	" in Ollama's queue or loading the model": " na fila do Ollama ou carregando o modelo",
	"agent · answers in each person's language": "agente · responde no idioma de quem escreve",
	"Build": "Construir",
	"Measure": "Medir",
	"What it knows": "O que ele sabe",
	"Hands": "Mãos",
	"the models that think. One drives, others route, reason or see.": "os modelos que pensam. Um conduz; outros roteiam, raciocinam ou enxergam.",
	"what it keeps between messages, and what it looks up in your documents.": "o que ele guarda entre mensagens e o que consulta nos seus documentos.",
	"what it can do in the world: your code's tools and MCP servers.": "o que ele consegue fazer no mundo: ferramentas do seu código e servidores MCP.",
	"other agents it hands work to.": "outros agentes para quem ele passa trabalho.",
	"Add a model": "Adicionar um modelo",
	"Add memory or documents": "Adicionar memória ou documentos",
	"Add a tool": "Adicionar uma ferramenta",
	"Add a teammate": "Adicionar um colega",
	"Show less": "Mostrar menos",
	"Show all": "Mostrar tudo",
	"waiting for you: answer in the chat": "esperando você: responda no chat",
	"stopped here": "parou aqui",
	"waiting": "aguardando",
	"starting": "começando",
	"done": "pronto",
	"receives": "recebe",
	"you": "você",
	" cold start: Ollama loads the model first": " partida a frio: o Ollama carrega o modelo antes",
	"Brain · memory · hands · documents · team": "Cérebro · memória · mãos · documentos · equipe",
	"brain": "cérebro",
	"memory": "memória",
	"hands": "mãos",
	"docs": "docs",
	"team": "equipe",
	"Got an agent from someone? Drop its ": "Recebeu um agente de alguém? Solte o ",
	" here, or click to pick the file.": " aqui, ou clique para escolher o arquivo.",
	"An agent is a model that can remember, use tools and hand work to others. Snap those parts together, watch it think step by step, and take it anywhere as one YAML file. Everything runs on the open-weight models of your own Ollama.": "Um agente é um modelo que lembra, usa ferramentas e passa trabalho para outros. Encaixe essas peças, veja ele pensar passo a passo e leve para onde quiser num único arquivo YAML. Tudo roda nos modelos open-weight do seu próprio Ollama.",
	"Start from a template, then snap on a brain, memory, tools and a team.": "Comece de um modelo pronto e encaixe cérebro, memória, ferramentas e equipe.",
	"Flows": "Fluxos",
	"Line agents up one after the other, side by side, with you approving in the middle.": "Enfileire agentes um após o outro, lado a lado, com você aprovando no meio.",
	"Recall": "Lembrar",
	"Route": "Rotear",
	"Think": "Pensar",
	"Act": "Agir",
	"Answer": "Responder",
	"Every answer goes around this loop: recall what it knows, pick a model, think, use tools, answer.": "Toda resposta passa por este ciclo: lembrar o que sabe, escolher o modelo, pensar, usar ferramentas, responder.",
	"Same as the person writing": "O mesmo de quem escreve",
	"The agent": "O agente",
	"Its instructions say who it is and what it is for. On every message it goes around the loop: recall, route, think, act, answer.": "As instruções dizem quem ele é e para que serve. A cada mensagem ele percorre o ciclo: lembrar, rotear, pensar, agir, responder.",
	"The brain": "O cérebro",
	"Drives the loop: reads the conversation, decides which tool to call, writes the answer. Needs native tool calling.": "Conduz o ciclo: lê a conversa, decide qual ferramenta chamar e escreve a resposta. Precisa de tool calling nativo.",
	"The router": "O roteador",
	"A small, fast model reads each request first and sends only the hard ones up to the reasoning model.": "Um modelo pequeno e rápido lê cada pedido primeiro e só manda os difíceis para o modelo de raciocínio.",
	"Reasoning": "Raciocínio",
	"A bigger model, used only when the router says the request is hard. Slow, but rarely called.": "Um modelo maior, usado só quando o roteador diz que o pedido é difícil. Lento, mas chamado raramente.",
	"The eyes": "Os olhos",
	"A multimodal model. The brain calls it through lookAtImage when the user sends an image.": "Um modelo multimodal. O cérebro chama ele pela lookAtImage quando alguém manda uma imagem.",
	"Search by meaning": "Busca por significado",
	"Turns memories and documents into vectors, so the agent finds them by meaning, not only by words.": "Transforma memórias e documentos em vetores, para o agente achar pelo sentido, não só pelas palavras.",
	"Short-term: the last turns of this conversation. Long-term: facts the agent saves with remember and gets back before answering, even in a new conversation.": "Curta: os últimos turnos desta conversa. Longa: fatos que o agente salva com remember e recupera antes de responder, mesmo numa conversa nova.",
	"Methods of your Java code, annotated with @Tool. The model decides when to call them; you decide which need your approval.": "Métodos do seu código Java, anotados com @Tool. O modelo decide quando chamar; você decide quais precisam da sua aprovação.",
	"Any Model Context Protocol server: its tools become this agent's tools. Run it as a command (stdio) or reach it over HTTP.": "Qualquer servidor Model Context Protocol: as ferramentas dele viram ferramentas deste agente. Rode como comando (stdio) ou acesse por HTTP.",
	"Your documents, cut into chunks. The agent gets searchKnowledge and answers from what it finds.": "Seus documentos, cortados em trechos. O agente ganha a searchKnowledge e responde com o que encontra.",
	"A teammate": "Um colega",
	"Another agent, with its own model and tools. This one writes it a task and gets the answer back: delegation.": "Outro agente, com modelo e ferramentas próprios. Este passa uma tarefa e recebe a resposta: delegação.",
	"Drag parts from the left onto the agent": "Arraste as peças da esquerda para o agente",
	"the user's language": "o idioma de quem escreve",
	"Describe what it does": "Descreva o que ele faz",
	"Drag onto the agent, or click to add": "Arraste até o agente, ou clique para adicionar",
	"Take it anywhere": "Levar",
	"Answers in": "Responde em",
	"Auto answers each person in the language they write in. Pick one to always answer in it, whatever the instructions are written in.": "Automático responde cada pessoa no idioma em que ela escreve. Escolha um idioma para responder sempre nele, seja qual for o idioma das instruções.",
	"Save the agent first.": "Salve o agente primeiro.",
	"The agent is a YAML file and a few lines of Java. Download it as a project that runs on its own, call it from any system, or embed it in your code.": "O agente é um arquivo YAML e poucas linhas de Java. Baixe como um projeto que roda sozinho, chame de qualquer sistema ou embuta no seu código.",
	"Download as a project": "Baixar como projeto",
	"Spring Boot + Docker Compose with Ollama, ready to run": "Spring Boot + Docker Compose com Ollama, pronto para rodar",
	"Call it over HTTP": "Chamar por HTTP",
	"POST /ask from any language, n8n, a bot…": "POST /ask de qualquer linguagem, n8n, um bot…",
	"Use it in Java": "Usar em Java",
	"inject AgentRunner and call run": "injete o AgentRunner e chame run",
	"Share the YAML": "Compartilhar o YAML",
	"paste it into another Forja, or open a pull request": "cole em outro Forja, ou abra um pull request",
	"What the project contains": "O que vem no projeto",
	"Drag agents here, in the order they should work": "Arraste agentes para cá, na ordem em que devem trabalhar",
	"Flow": "Fluxo",
	"Steps run in order. Pull a wire from a step's dot to another to move it right after.": "Os passos rodam em ordem. Puxe um fio do ponto de um passo até outro para colocá-lo logo depois.",
	"Parts": "Peças",
	"Each step is an agent with its own model, tools and a fresh conversation. It gets what you send, or the step before, and its answer goes on.": "Cada passo é um agente com modelo, ferramentas e conversa próprios. Ele recebe o que você mandou, ou o passo anterior, e a resposta dele segue adiante.",
	"working now": "trabalhando agora",
	"waiting for you": "esperando você",
	"not yet": "ainda não",
	"Why do birds migrate?": "Por que os pássaros migram?",
	"The history of the espresso machine": "A história da máquina de espresso",
	"Add a task: renew my passport next friday": "Adicione uma tarefa: renovar meu passaporte na próxima sexta",
	"What do I have to do?": "O que eu tenho para fazer?",
	"Remember that I prefer short answers": "Lembre que eu prefiro respostas curtas",
	"What can you do?": "O que você sabe fazer?",
	"Explain in two lines what you are for": "Explique em duas linhas para que você serve",
	"Send a topic. Each step lights up on the right as it works, with its time and what it hands on.": "Mande um tema. Cada passo acende à direita enquanto trabalha, com o tempo e o que entrega adiante.",
	"Every move it makes lights up on the right: what it recalls, which model thinks, which tool it uses.": "Cada movimento dele acende à direita: o que lembra, qual modelo pensa, qual ferramenta usa.",
	"x-ray of this answer": "raio-x desta resposta",
	"Waiting for your approval…": "Esperando sua aprovação…",
	"Hi! What can you do?": "Oi! O que você sabe fazer?",
};

/** Template texts: translated only where a template is shown, never in an agent's own description. */
const PT_TEMPLATES = {
	"Remembers you, keeps your notes and tasks, asks before acting on others.": "Lembra de você, guarda suas notas e tarefas, pede antes de agir por você.",
	"Finds facts and returns them as short notes with sources.": "Encontra fatos e devolve notas curtas com as fontes.",
	"Turns notes into a short, clear text.": "Transforma notas num texto curto e claro.",
	"Answers questions from your documents, and only from them.": "Responde com base nos seus documentos, e só neles.",
};

/** Strings with values inside: [pattern, Portuguese with $1, $2…]. */
const PT_PATTERNS = [
	[/^Stopped at '(.+)': No answer in time$/, "Parou em '$1': ninguém respondeu a tempo"],
	[/^Stopped at '(.+)': not approved$/, "Parou em '$1': não aprovado"],
	[/^Stopped at '(.+)': (.+)$/, "Parou em '$1': $2"],
	[/^changes against (.+)$/, "mudanças em relação a $1"],
	[/^(\d+) words cut · (\d+) added$/, "$1 palavras cortadas · $2 acrescentadas"],
	[/^The last (\d+) runs$/, "As últimas $1 execuções"],
	[/^This conversation · (\d+) earlier messages$/, "Esta conversa · $1 mensagens anteriores"],
	[/^first word after (.+)$/, "primeira palavra após $1"],
	[/^waited (.+)$/, "esperou $1"], [/^read (\d+) tokens in (.+)$/, "leu $1 tokens em $2"], [/^wrote (\d+) in (.+)$/, "escreveu $1 em $2"],
	[/^agent · answers in (.+)$/, "agente · responde em $1"],
	[/^Step (\d+) of (\d+)$/, "Passo $1 de $2"],
	[/^loading (.+) into memory: with no GPU this takes a minute or two$/, "carregando $1 na memória: sem GPU isso leva um ou dois minutos"],
	[/^loading (.+) into memory…$/, "carregando $1 na memória…"], [/^loading (.+) into memory$/, "carregando $1 na memória"],
	[/^(.+) is not in memory yet: Ollama is loading it\. With no GPU this takes a minute or two, then it stays warm\.$/, "$1 ainda não está na memória: o Ollama está carregando. Sem GPU isso leva um ou dois minutos; depois ele fica quente."],
	[/^(.+) is thinking$/, "$1 pensando"], [/^writing · (\d+) characters$/, "escrevendo · $1 caracteres"],
	[/^x-ray · (\d+) events · (.+)$/, "raio-x · $1 eventos · $2"], [/^(\d+) steps, in order$/, "$1 passos, em ordem"], [/^(\d+) steps$/, "$1 passos"],
	[/^Talk to (.+)$/, "Converse com $1"], [/^(brain|memory|hands|docs|team) (\d+)$/, (m, w, n) => `${PT[w]} ${n}`],
	[/^Replace the agent (.+)\?$/, "Substituir o agente $1?"], [/^(.+) imported$/, "$1 importado"],
	[/^(.+) copied$/, "$1 copiado"], [/^(\d+) lines$/, "$1 linhas"],
	[/^Ollama · (\d+) models$/, "Ollama · $1 modelos"],
	[/^Agents · (\d+)$/, "Agentes · $1"], [/^Flows · (\d+)$/, "Fluxos · $1"],
	[/^Ollama is not answering at (.+?)\. Start it, or set forja\.ollama-url\.$/, "O Ollama não responde em $1. Ligue-o ou ajuste forja.ollama-url."],
	[/^Ollama is not answering at (.+)\.$/, "O Ollama não responde em $1."],
	[/^last (\d+) turns$/, "últimos $1 turnos"], [/^recall (\d+)$/, "lembra $1"],
	[/^Step (\d+) · (.+)$/, (m, n, s) => `Passo ${n} · ${t(s)}`], [/^step (\d+) · (.+)$/, "passo $1 · $2"],
	[/^(.+) applied$/, (m, s) => `${t(s)} aplicado`],
	[/^Saved as agents\/(.+)\.yaml\. Commit it, review it, share it\.$/, "Salvo em agents/$1.yaml. Versione, revise, compartilhe."],
	[/^(\d+) documents · (\d+) chunks$/, "$1 documentos · $2 trechos"], [/^(\d+) docs · (\d+) chunks$/, "$1 docs · $2 trechos"],
	[/^(.+) has no native tool calling: as the brain, it will run as a plain chat model\.$/, "$1 não tem tool calling nativo: como cérebro, vai rodar como chat simples."],
	[/^Search uses (.+)\.$/, (m, s) => `A busca usa ${s.replace("word matching", "palavras-chave").replace(" (not installed: word matching for now)", " (não instalado: por enquanto, palavras-chave)").replace("palavras-chave (not installed: palavras-chave for now)", "palavras-chave")}.`],
	[/^Becomes a tool named "(.+)": this agent writes it a task, and gets its answer back\. The teammate runs with its own model \((.+)\) and tools, in a conversation of its own\.$/,
		"Vira uma ferramenta chamada \"$1\": este agente passa uma tarefa e recebe a resposta. O colega roda com seu modelo ($2) e ferramentas, numa conversa só dele."],
	[/^Delete the agent (.+)\?$/, "Excluir o agente $1?"], [/^Delete the flow (.+)\?$/, "Excluir o fluxo $1?"],
	[/^(.+) now runs after (.+)$/, "$1 agora roda depois de $2"],
	[/^(\d+) steps\. Click a step to edit it\.$/, "$1 passos. Clique num passo para editar."],
	[/^Send a topic: it goes through (\d+) steps\.$/, "Mande um tema: ele passa por $1 passos."],
	[/^Message (.+)…$/, "Mensagem para $1…"], [/^Attach an image \((.+) looks at it\)$/, "Anexar imagem ($1 olha para ela)"],
	[/^(.+) thinking$/, (m, s) => `${s === "model" ? "modelo" : s} pensando`], [/^using (.+)$/, "usando $1"],
	[/^(.+) is working on (.+)…$/, "$1 está trabalhando em $2…"], [/^(\d+) steps · (.+)$/, "$1 passos · $2"],
	[/^(.+) wants to run (.+)$/, "$1 quer rodar $2"], [/^Done: $/, "Feito: "], [/^Declined\. $/, "Recusado. "],
	[/^router (.+) said $/, "o roteador $1 disse "], [/^recalled (\d+) memories$/, "lembrou $1 memórias"], [/^(.+) answered$/, "$1 respondeu"],
	[/^ (.+) · (\d+) in \/ (\d+) out · (.+) tok\/s$/, " $1 · $2 entrada / $3 saída · $4 tok/s"],
	[/^model failed: (.+)$/, "o modelo falhou: $1"], [/^(.+) failed: (.+)$/, "$1 falhou: $2"],
	[/^step (.+) done$/, "passo $1 concluído"], [/^step (.+)$/, "passo $1"], [/^MCP (.+) unavailable: (.+)$/, "MCP $1 indisponível: $2"],
	[/^run failed: (.+)$/, "execução falhou: $1"], [/^(approved|rejected) (.*)$/, (m, a, r) => `${a === "approved" ? "aprovado" : "recusado"} ${r}`],
	[/^first word · (.+)$/, "primeira palavra · $1"],
	[/^(.+) has long-term memory turned off\. Turn it on in the Memory step of the builder\.$/, "$1 está com a memória longa desligada. Ligue no passo Memória do construtor."],
	[/^(.+) remembers nothing yet\. Tell it something about you in the Playground, or add it here\.$/, "$1 ainda não lembra de nada. Conte algo sobre você no Playground, ou adicione aqui."],
	[/^Forget everything (.+) remembers\?$/, "Esquecer tudo que $1 lembra?"],
	[/^Documents are cut into chunks(.*)\. An agent with this base attached gets a searchKnowledge tool and decides when to use it\. Without an embedding model installed, search falls back to keywords\.$/,
		(m, e) => `Os documentos são cortados em trechos${e.replace(" and embedded with ", " e vetorizados com ")}. Um agente com esta base ganha a ferramenta searchKnowledge e decide quando usar. Sem modelo de embedding instalado, a busca usa palavras-chave.`],
	[/^Add to (.+)$/, "Adicionar em $1"], [/^Reading (.+)…$/, "Lendo $1…"],
	[/^(.+): (\d+) chunks in (.+?)( \(keywords only: no embedding model\))?$/, (m, d, c, ms, k) => `${d}: ${c} trechos em ${ms}${k ? " (só palavras-chave: sem modelo de embedding)" : ""}`],
	[/^(\d+) chunks · (.+)k chars · (.+)$/, "$1 trechos · $2 mil caracteres · $3"], [/^(.+) #(\d+) · score (.+)$/, "$1 #$2 · nota $3"],
	[/^ loaded in (.+), (\d+) cases$/, " carregado em $1, $2 casos"], [/^ · (\d+)\/(\d+) passed · (.+) tok\/s$/, " · $1/$2 passaram · $3 tok/s"],
	[/^(.+) pts · (.+)$/, "$1 pts · $2"],
	[/^for (.+)$/, "de $1"], [/^Delete (.+) (todas as bases de conhecimento|de .+)\? This cannot be undone\.$/, (m, w, s) => `Apagar ${t(w.charAt(0).toUpperCase() + w.slice(1)).toLowerCase()} ${s}? Não dá para desfazer.`],
	[/^Removed (\d+) rows\.$/, "$1 linhas removidas."], [/^Removed (\d+)$/, "$1 removidos"],
];

/** Fixed texts only: used for everything on screen, so user and model text is never touched. */
export function tExact(s) {
	if (lang === "en" || typeof s !== "string" || !s) return s;
	const hit = PT[s];
	return hit === undefined ? s : hit;
}

/** Fixed texts and texts with values in them: call it where the code builds such a text. */
export function t(s) {
	if (lang === "en" || typeof s !== "string" || !s) return s;
	const hit = PT[s] ?? PT_TEMPLATES[s];
	if (hit !== undefined) return hit;
	for (const [re, rep] of PT_PATTERNS) {
		if (re.test(s)) return s.replace(re, rep);
	}
	return s;
}
