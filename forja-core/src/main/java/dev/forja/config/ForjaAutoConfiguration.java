package dev.forja.config;

import java.nio.file.Path;
import java.time.ZoneId;

import javax.sql.DataSource;

import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

import dev.forja.crivo.Crivo;
import dev.forja.flow.Approvals;
import dev.forja.flow.FlowStore;
import dev.forja.knowledge.KnowledgeStore;
import dev.forja.mcp.McpConnections;
import dev.forja.memory.MemoryStore;
import dev.forja.model.ModelProfiles;
import dev.forja.model.OllamaModels;
import dev.forja.spec.AgentVersions;
import dev.forja.trigger.Triggers;
import dev.forja.model.Providers;
import dev.forja.secret.Secrets;
import dev.forja.tool.http.HttpToolStore;
import dev.forja.tool.http.HttpTools;
import dev.forja.tool.script.ScriptRuntime;
import dev.forja.tool.script.ScriptTools;
import dev.forja.reliability.Confirmations;
import dev.forja.run.AgentRunner;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSmith;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.ToolCatalog;
import dev.forja.tool.builtin.ClockTools;
import dev.forja.tool.builtin.WebSearchTools;

/**
 * Everything Forja needs, wired from {@code forja.*} properties.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@EnableConfigurationProperties(ForjaProperties.class)
public class ForjaAutoConfiguration {

	@Bean
	ForjaDatabase forjaDatabase(ForjaProperties props) {
		return new ForjaDatabase(Path.of(props.dataDir()));
	}

	/** The application gets the same SQLite database, unless it brings its own. */
	@Bean
	@ConditionalOnMissingBean(DataSource.class)
	DataSource dataSource(ForjaDatabase db) {
		return db.dataSource();
	}

	@Bean
	ZoneId forjaZone(ForjaProperties props) {
		return props.zone() == null || props.zone().isBlank() ? ZoneId.systemDefault() : ZoneId.of(props.zone());
	}

	@Bean
	AgentSpecStore agentSpecStore(ForjaProperties props) {
		return new AgentSpecStore(Path.of(props.agentsDir()));
	}

	@Bean
	FlowStore flowStore(ForjaProperties props) {
		return new FlowStore(Path.of(props.flowsDir()));
	}

	@Bean
	Approvals approvals() {
		return new Approvals();
	}

	@Bean
	Secrets forjaSecrets(ForjaDatabase db) {
		return new Secrets(db.jdbc());
	}

	@Bean
	Providers forjaProviders(ForjaDatabase db, Secrets secrets) {
		return new Providers(db.jdbc(), secrets);
	}

	@Bean
	OllamaModels ollamaModels(ForjaProperties props, Providers providers, ModelProfiles profiles) {
		OllamaModels models = new OllamaModels(props.ollamaUrl(), props.keepAlive());
		models.setProviders(providers);
		models.setProfiles(profiles);
		return models;
	}

	@Bean
	ModelProfiles modelProfiles(ForjaDatabase db) {
		return new ModelProfiles(db.jdbc());
	}

	@Bean
	AgentVersions agentVersions(ForjaDatabase db, AgentSpecStore specs) {
		AgentVersions versions = new AgentVersions(db.jdbc(), specs);
		specs.onSave(versions::record);
		return versions;
	}

	@Bean(destroyMethod = "close")
	Triggers forjaTriggers(ForjaProperties props, AgentRunner runner, Secrets secrets) {
		Triggers triggers = new Triggers(Path.of(props.triggersDir()), runner);
		triggers.setSecrets(secrets); // Telegram bot tokens
		return triggers;
	}

	@Bean
	HttpTools httpTools(ForjaProperties props, ToolCatalog catalog, Secrets secrets) {
		return new HttpTools(new HttpToolStore(Path.of(props.toolsDir())), catalog, secrets);
	}

	@Bean(destroyMethod = "close")
	ScriptRuntime forjaScriptRuntime() {
		return new ScriptRuntime();
	}

	@Bean
	ScriptTools scriptTools(ForjaProperties props, ScriptRuntime runtime, ToolCatalog catalog, Secrets secrets,
			ForjaDatabase db, OllamaModels models) {
		return new ScriptTools(Path.of(props.toolsDir()), runtime, catalog, secrets, db.jdbc(), models);
	}

	@Bean
	ToolCatalog toolCatalog(ApplicationContext context, ForjaProperties props, ZoneId forjaZone) {
		ToolCatalog catalog = new ToolCatalog(context);
		catalog.register("clock", "Date, time and calendar math", new ClockTools(forjaZone));
		if (props.searxngUrl() != null && !props.searxngUrl().isBlank()) {
			catalog.register("web-search", "Search the web through your own SearXNG",
					new WebSearchTools(props.searxngUrl(), props.searchLanguage()));
		}
		return catalog;
	}

	/** The agentsmith toolset: lets an agent create other agents, checked against what is installed. */
	@Bean
	AgentSmith agentSmith(AgentSpecStore specs, ToolCatalog catalog, OllamaModels models, KnowledgeStore knowledge) {
		AgentSmith smith = new AgentSmith(specs, catalog, models, knowledge);
		catalog.register("agentsmith", "Create new agents: one responsibility, the right tools, checked before saving", smith);
		return smith;
	}

	@Bean
	McpConnections mcpConnections() {
		return new McpConnections();
	}

	@Bean
	MemoryStore memoryStore(ForjaDatabase db) {
		return new MemoryStore(db.jdbc());
	}

	@Bean
	KnowledgeStore knowledgeStore(ForjaDatabase db) {
		return new KnowledgeStore(db.jdbc());
	}

	@Bean
	RunStore runStore(ForjaDatabase db) {
		return new RunStore(db.jdbc());
	}

	@Bean
	Confirmations confirmations() {
		return new Confirmations();
	}

	@Bean
	@ConditionalOnMissingBean
	SessionService forjaSessionService() {
		return DefaultSessionService.builder().sessionRepository(InMemorySessionRepository.builder().build()).build();
	}

	@Bean
	AgentRunner agentRunner(ForjaProperties props, AgentSpecStore specs, FlowStore flows, OllamaModels models, ToolCatalog catalog,
			McpConnections mcp, MemoryStore memory, KnowledgeStore knowledge, RunStore runs,
			Confirmations confirmations, Approvals approvals, SessionService sessions, ZoneId forjaZone,
			AgentVersions versions) {
		AgentRunner runner = new AgentRunner(specs, flows, models, catalog, mcp, memory, knowledge, runs,
				confirmations, approvals, sessions, forjaZone);
		runner.setEmbeddingModel(props.embeddingModel());
		runner.setVersions(versions);
		return runner;
	}

	/** Inject it to call an agent from your own code: {@code agents.ask("helper", text)}. */
	@Bean
	@ConditionalOnMissingBean
	dev.forja.Agents forjaAgents(AgentRunner runner) {
		return new dev.forja.Agents(runner);
	}

	@Bean
	Crivo crivo(ForjaProperties props, AgentRunner runner, OllamaModels models, ForjaDatabase db) {
		return new Crivo(Path.of(props.crivoDir()), runner, models, db.jdbc());
	}

}
