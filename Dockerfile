# Forja: the Studio, the example agents and everything they need, in one image.
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY forja-core/pom.xml forja-core/
COPY forja-studio/pom.xml forja-studio/
COPY examples/assistant/pom.xml examples/assistant/
# every module of the reactor needs its pom, even the ones not built here
COPY forja-spring-boot-starter/pom.xml forja-spring-boot-starter/
COPY forja-studio-spring-boot-starter/pom.xml forja-studio-spring-boot-starter/
COPY examples/minimal/pom.xml examples/minimal/
RUN mvn -q -B dependency:go-offline -DexcludeArtifactIds=forja-core,forja-studio || true
COPY forja-core forja-core
COPY forja-studio forja-studio
COPY examples/assistant/src examples/assistant/src
RUN mvn -q -B package -DskipTests -pl examples/assistant -am

FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/examples/assistant/target/forja-example-assistant-*.jar app.jar
# The example agents, flows, tools and test cases: copied to /data on the first start only,
# so what you build in the Studio is never overwritten by an update.
COPY examples/assistant/agents seed/agents
COPY examples/assistant/flows seed/flows
COPY examples/assistant/tools seed/tools
COPY examples/assistant/crivo seed/crivo
COPY deploy/entrypoint.sh entrypoint.sh
RUN chmod +x entrypoint.sh
ENV OLLAMA_URL=http://ollama:11434 SERVER_PORT=8080
EXPOSE 8080
VOLUME /data
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=30 \
  CMD curl -fs -o /dev/null http://localhost:8080/forja/index.html || exit 1
ENTRYPOINT ["/app/entrypoint.sh"]
