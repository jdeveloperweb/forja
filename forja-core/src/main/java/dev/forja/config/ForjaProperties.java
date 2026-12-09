package dev.forja.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything under {@code forja.*}.
 *
 * @param ollamaUrl where Ollama listens
 * @param keepAlive how long Ollama keeps a model in memory after a call
 * @param agentsDir folder of the agent YAML files
 * @param flowsDir folder of the flow YAML files
 * @param toolsDir folder of the tools made in the Studio (one YAML each)
 * @param crivoDir folder of the Crivo case files
 * @param dataDir folder of the SQLite database
 * @param zone timezone used to tell the agent what time it is
 * @param searxngUrl a SearXNG instance for the {@code web-search} toolset (optional)
 * @param searchLanguage the language of web results
 * @param embeddingModel the embedding model for memory and knowledge, when an agent does
 * not name one (without any, search falls back to matching words)
 * @param triggersDir folder of the triggers (schedules and webhooks that start runs)
 */
@ConfigurationProperties("forja")
public record ForjaProperties(String ollamaUrl, String keepAlive, String agentsDir, String flowsDir, String toolsDir, String crivoDir,
		String dataDir,
		String zone, String searxngUrl, String searchLanguage, String embeddingModel, String triggersDir) {

	public ForjaProperties {
		ollamaUrl = blank(ollamaUrl) ? "http://localhost:11434" : ollamaUrl;
		keepAlive = blank(keepAlive) ? "30m" : keepAlive;
		agentsDir = blank(agentsDir) ? "agents" : agentsDir;
		flowsDir = blank(flowsDir) ? "flows" : flowsDir;
		toolsDir = blank(toolsDir) ? "tools" : toolsDir;
		crivoDir = blank(crivoDir) ? "crivo" : crivoDir;
		dataDir = blank(dataDir) ? "data" : dataDir;
		searchLanguage = blank(searchLanguage) ? "en" : searchLanguage;
		triggersDir = blank(triggersDir) ? "triggers" : triggersDir;
	}

	private static boolean blank(String s) {
		return s == null || s.isBlank();
	}

}
