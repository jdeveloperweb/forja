# forja-studio-spring-boot-starter

Everything in `forja-spring-boot-starter`, plus the Forja Studio at `/forja/` and the HTTP APIs
(`/forja/api/agents/{name}/ask`, OpenAI- and Anthropic-compatible endpoints, webhooks).

```xml
<dependency>
  <groupId>dev.forja</groupId>
  <artifactId>forja-studio-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Brings Spring MVC. Protect it with `forja.password`; turn the UI off with `forja.studio.enabled=false`.

Guide: https://github.com/jdeveloperweb/forja/blob/main/docs/java-starter.md
