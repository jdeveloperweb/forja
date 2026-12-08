package dev.forja.studio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.ai.tool.ToolCallback;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dev.forja.spec.AgentSpec;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.ToolCatalog;

/**
 * Turns an agent into a project you can take anywhere: a Spring Boot app with the agent's
 * YAML (and its teammates'), stubs for the toolsets it uses that only this app provides, a
 * Dockerfile and a Compose file with Ollama. The same files back the Studio's export view
 * and the zip download.
 */
public class AgentExport {

	/** Toolsets that ship with Forja: the exported project gets them for free. */
	private static final Set<String> BUILT_IN = Set.of("clock", "web-search", "code-runner", "toolsmith", "agentsmith");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final AgentSpecStore agents;

	private final ToolCatalog catalog;

	private dev.forja.tool.http.HttpToolStore httpTools;

	private java.util.function.Predicate<String> hosted = m -> false;

	public AgentExport(AgentSpecStore agents, ToolCatalog catalog) {
		this.agents = agents;
		this.catalog = catalog;
	}

	/** Tools made in the Studio travel as their YAML; hosted models are not pulled into Ollama. */
	public void setKit(dev.forja.tool.http.HttpToolStore httpTools, java.util.function.Predicate<String> hosted) {
		this.httpTools = httpTools;
		this.hosted = hosted;
	}

	private java.util.function.Function<String, java.util.Optional<String>> scripts = n -> java.util.Optional.empty();

	/** Tools written in TypeScript travel as their .ts file: the project runs them the same way. */
	public void setScripts(java.util.function.Function<String, java.util.Optional<String>> scripts) {
		this.scripts = scripts;
	}

	private boolean madeInStudio(String toolset) {
		return this.httpTools != null && this.httpTools.find(toolset).isPresent();
	}

	/** Path to content, in the order a reader should open them. */
	public Map<String, String> files(String name, boolean portuguese) {
		AgentSpec root = this.agents.get(name);
		List<AgentSpec> crew = withTeam(root);
		Set<String> models = new LinkedHashSet<>();
		Set<String> toolsets = new LinkedHashSet<>();
		for (AgentSpec a : crew) {
			AgentSpec.Models m = a.models();
			for (String model : new String[] { m.chat(), m.router(), m.reasoning(), m.vision(), m.embedding() }) {
				if (model != null && !model.isBlank()) {
					models.add(model);
				}
			}
			toolsets.addAll(a.tools());
		}
		models.removeIf(this.hosted);
		Map<String, String> files = new LinkedHashMap<>();
		files.put("README.md", readme(root, crew, models, toolsets, portuguese));
		for (AgentSpec a : crew) {
			files.put("agents/" + a.name() + ".yaml", this.agents.toYaml(a));
		}
		files.put("src/main/java/app/Application.java", application(root));
		for (String toolset : toolsets) {
			java.util.Optional<String> script = this.scripts.apply(toolset);
			if (script.isPresent()) {
				files.put("tools/" + toolset + ".ts", script.get());
			}
			else if (madeInStudio(toolset)) {
				files.put("tools/" + toolset + ".yaml", this.httpTools.toYaml(this.httpTools.find(toolset).get()));
			}
			else if (!BUILT_IN.contains(toolset)) {
				files.put("src/main/java/app/" + className(toolset) + ".java", stub(toolset));
			}
		}
		files.put("src/main/resources/application.yaml", properties());
		files.put("pom.xml", pom(root));
		files.put("Dockerfile", dockerfile(files.keySet().stream().anyMatch(f -> f.startsWith("tools/"))));
		files.put("docker-compose.yml", compose(models));
		return files;
	}

	public byte[] zip(String name, boolean portuguese) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
			for (Map.Entry<String, String> file : files(name, portuguese).entrySet()) {
				zip.putNextEntry(new ZipEntry(name + "/" + file.getKey()));
				zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return bytes.toByteArray();
	}

	/** The agent and every teammate it can reach, each once. */
	private List<AgentSpec> withTeam(AgentSpec root) {
		Map<String, AgentSpec> seen = new LinkedHashMap<>();
		Deque<AgentSpec> todo = new ArrayDeque<>(List.of(root));
		while (!todo.isEmpty()) {
			AgentSpec a = todo.pop();
			if (seen.putIfAbsent(a.name(), a) != null) {
				continue;
			}
			for (String mate : a.team()) {
				this.agents.find(mate).ifPresent(todo::add);
			}
		}
		return List.copyOf(seen.values());
	}

	private String readme(AgentSpec root, List<AgentSpec> crew, Set<String> models, Set<String> toolsets,
			boolean pt) {
		StringBuilder pulls = new StringBuilder();
		models.forEach(m -> pulls.append("ollama pull ").append(m).append('\n'));
		List<String> custom = toolsets.stream().filter(t -> !BUILT_IN.contains(t) && !madeInStudio(t)).toList();
		String stubs = custom.isEmpty() ? ""
				: (pt ? "\n## Ferramentas para implementar\n\nO agente usa ferramentas que eram do app de origem: "
						+ "os arquivos abaixo trazem os métodos com a mesma assinatura, prontos para você preencher.\n\n"
						: "\n## Tools to implement\n\nThe agent uses tools the original app provided: the files below have "
								+ "the same method signatures, ready for you to fill in.\n\n")
						+ String.join("\n", custom.stream()
							.map(t -> "- `src/main/java/app/" + className(t) + ".java` (" + t + ")")
							.toList())
						+ "\n";
		String team = crew.size() < 2 ? ""
				: (pt ? "\nVem junto com a equipe: " : "\nComes with its team: ")
						+ String.join(", ", crew.subList(1, crew.size()).stream().map(AgentSpec::name).toList()) + ".\n";
		String n = root.name();
		if (pt) {
			return """
					# %s

					%s
					%s
					Agente modelado no [Forja](https://github.com/forja-dev/forja): roda em modelos open-weight no seu \
					próprio Ollama, sem chave de API paga.

					## Rodar com Docker

					```bash
					docker compose up -d
					%s```

					Abra http://localhost:8080 para o Studio, ou chame o agente direto:

					```bash
					curl -s localhost:8080/forja/api/agents/%s/ask \\
					  -H 'Content-Type: application/json' \\
					  -d '{"text": "Oi! O que você sabe fazer?", "session": "usuario-1"}'
					```

					## Rodar com Maven

					```bash
					%s./mvnw spring-boot:run   # ou: mvn spring-boot:run
					```

					## Usar dentro do seu código Java

					```java
					String resposta = forja.run(
					    AgentRunner.Request.agent("%s", "usuario-1", "Oi!", List.of(), "meu-app"),
					    evento -> {}, Duration.ofMinutes(3)).output();
					```

					O agente inteiro está em `agents/%s.yaml`: mude, versione, revise como qualquer código.
					%s
					Em produção, desligue o Studio com `forja.studio.enabled=false` e mantenha só o `/ask`
					atrás da sua autenticação.
					""".formatted(n, root.description() == null ? "" : root.description(), team,
					pulls.toString().replace("ollama pull", "docker compose exec ollama ollama pull"), n, pulls, n, n,
					stubs);
		}
		return """
				# %s

				%s
				%s
				An agent modelled in [Forja](https://github.com/forja-dev/forja): it runs on open-weight models in your \
				own Ollama, with no paid API key.

				## Run with Docker

				```bash
				docker compose up -d
				%s```

				Open http://localhost:8080 for the Studio, or call the agent directly:

				```bash
				curl -s localhost:8080/forja/api/agents/%s/ask \\
				  -H 'Content-Type: application/json' \\
				  -d '{"text": "Hi! What can you do?", "session": "user-1"}'
				```

				## Run with Maven

				```bash
				%s./mvnw spring-boot:run   # or: mvn spring-boot:run
				```

				## Use it from your own Java code

				```java
				String answer = forja.run(
				    AgentRunner.Request.agent("%s", "user-1", "Hi!", List.of(), "my-app"),
				    event -> {}, Duration.ofMinutes(3)).output();
				```

				The whole agent is `agents/%s.yaml`: change it, version it, review it like any code.
				%s
				In production, turn the Studio off with `forja.studio.enabled=false` and keep only `/ask`
				behind your own authentication.
				""".formatted(n, root.description() == null ? "" : root.description(), team,
				pulls.toString().replace("ollama pull", "docker compose exec ollama ollama pull"), n, pulls, n, n,
				stubs);
	}

	private static String application(AgentSpec root) {
		return """
				package app;

				import java.time.Duration;
				import java.util.List;
				import java.util.Map;

				import org.springframework.boot.SpringApplication;
				import org.springframework.boot.autoconfigure.SpringBootApplication;
				import org.springframework.web.bind.annotation.PostMapping;
				import org.springframework.web.bind.annotation.RequestBody;
				import org.springframework.web.bind.annotation.RestController;

				import dev.forja.run.AgentRunner;

				/**
				 * The agent lives in agents/%1$s.yaml. Forja loads it, the Studio comes up at /forja.
				 */
				@SpringBootApplication
				public class Application {

					public static void main(String[] args) {
						SpringApplication.run(Application.class, args);
					}

					/** An example of calling the agent from your own code. */
					@RestController
					static class Chat {

						private final AgentRunner forja;

						Chat(AgentRunner forja) {
							this.forja = forja;
						}

						@PostMapping("/chat")
						Map<String, String> chat(@RequestBody Map<String, String> body) {
							AgentRunner.Request request = AgentRunner.Request.agent("%1$s", body.getOrDefault("user", "anonymous"),
									body.get("text"), List.of(), "app");
							return Map.of("answer", this.forja.run(request, event -> {
							}, Duration.ofMinutes(3)).output());
						}

					}

				}
				""".formatted(root.name());
	}

	/** A toolset class with the same tools, names and parameters, and empty bodies. */
	private String stub(String toolset) {
		ToolCatalog.Entry entry = this.catalog.toolsets()
			.stream()
			.filter(e -> e.name().equals(toolset))
			.findFirst()
			.orElse(null);
		StringBuilder methods = new StringBuilder();
		for (ToolCallback cb : entry == null ? List.<ToolCallback>of() : entry.callbacks()) {
			var def = cb.getToolDefinition();
			StringBuilder params = new StringBuilder();
			try {
				JsonNode schema = JSON.readTree(def.inputSchema());
				JsonNode props = schema.path("properties");
				Set<String> required = new LinkedHashSet<>();
				schema.path("required").forEach(r -> required.add(r.asString()));
				for (String p : props.propertyNames()) {
					JsonNode prop = props.get(p);
					if (!params.isEmpty()) {
						params.append(", ");
					}
					params.append("@ToolParam(description = ")
						.append(quote(prop.path("description").asString("")))
						.append(required.contains(p) ? "" : ", required = false")
						.append(") ")
						.append(javaType(prop.path("type").asString("string")))
						.append(' ')
						.append(p);
				}
			}
			catch (RuntimeException ex) {
				// a schema we cannot read: the method keeps no parameters, the comment says so
				params.setLength(0);
			}
			methods.append("""

						@Tool(description = %s)
						public String %s(%s) {
							// TODO: do the work, and return a short sentence the model can read
							return "Not implemented yet.";
						}
					""".formatted(quote(def.description()), def.name(), params));
		}
		return """
				package app;

				import org.springframework.ai.tool.annotation.Tool;
				import org.springframework.ai.tool.annotation.ToolParam;

				import dev.forja.tool.Toolset;

				/** %s */
				@Toolset(name = "%s", description = %s)
				public class %s {
				%s
				}
				""".formatted(entry == null ? "A toolset this agent uses." : entry.description(), toolset,
				quote(entry == null ? "" : entry.description()), className(toolset), methods);
	}

	private static String properties() {
		return """
				spring:
				  threads:
				    virtual:
				      enabled: true

				forja:
				  ollama-url: ${OLLAMA_URL:http://localhost:11434}
				  keep-alive: 30m
				  embedding-model: ${FORJA_EMBEDDING_MODEL:nomic-embed-text}
				  zone: ${TZ:America/Sao_Paulo}
				  tools-dir: tools
				""";
	}

	private static String pom(AgentSpec root) {
		return """
				<?xml version="1.0" encoding="UTF-8"?>
				<project xmlns="http://maven.apache.org/POM/4.0.0"
				         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
				         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
					<modelVersion>4.0.0</modelVersion>
					<parent>
						<groupId>org.springframework.boot</groupId>
						<artifactId>spring-boot-starter-parent</artifactId>
						<version>4.2.0</version>
						<relativePath/>
					</parent>
					<groupId>app</groupId>
					<artifactId>%s</artifactId>
					<version>0.1.0</version>

					<properties>
						<java.version>21</java.version>
					</properties>

					<dependencies>
						<!-- the agent runtime and the Studio; leave out the Studio with forja.studio.enabled=false -->
						<dependency>
							<groupId>dev.forja</groupId>
							<artifactId>forja-studio</artifactId>
							<version>0.1.0-SNAPSHOT</version>
						</dependency>
					</dependencies>

					<build>
						<plugins>
							<plugin>
								<groupId>org.springframework.boot</groupId>
								<artifactId>spring-boot-maven-plugin</artifactId>
							</plugin>
						</plugins>
					</build>
				</project>
				""".formatted(root.name());
	}

	private static String dockerfile(boolean tools) {
		return """
				FROM maven:3.9-eclipse-temurin-21 AS build
				WORKDIR /src
				COPY . .
				RUN mvn -q -B package -DskipTests

				FROM eclipse-temurin:21-jre
				WORKDIR /app
				COPY --from=build /src/target/*.jar app.jar
				COPY agents agents
				%sEXPOSE 8080
				ENTRYPOINT ["java", "-jar", "app.jar"]
				""".formatted(tools ? "COPY tools tools\n" : "");
	}

	private static String compose(Set<String> models) {
		return """
				# Ollama and the agent. Models stay in the "ollama" volume between restarts.
				# First run: docker compose exec ollama ollama pull %s
				services:
				  ollama:
				    image: ollama/ollama
				    volumes: [ollama:/root/.ollama]
				    environment:
				      OLLAMA_MAX_LOADED_MODELS: "2"
				      OLLAMA_KEEP_ALIVE: 30m
				  agent:
				    build: .
				    ports: ["8080:8080"]
				    environment:
				      OLLAMA_URL: http://ollama:11434
				    volumes: [./agents:/app/agents, data:/app/data]
				    depends_on: [ollama]
				volumes:
				  ollama:
				  data:
				""".formatted(String.join(" && ollama pull ", models));
	}

	static String className(String toolset) {
		StringBuilder out = new StringBuilder();
		for (String part : toolset.split("[^A-Za-z0-9]+")) {
			if (!part.isEmpty()) {
				out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
			}
		}
		return out + "Tools";
	}

	private static String javaType(String jsonType) {
		return switch (jsonType) {
			case "integer" -> "Integer";
			case "number" -> "Double";
			case "boolean" -> "Boolean";
			case "array" -> "java.util.List<String>";
			default -> "String";
		};
	}

	private static String quote(String s) {
		return "\"" + (s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")) + "\"";
	}

}
