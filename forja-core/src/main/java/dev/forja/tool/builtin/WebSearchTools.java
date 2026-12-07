package dev.forja.tool.builtin;

import java.util.List;
import java.util.Map;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/**
 * Web search through a self-hosted SearXNG: no API key, nothing leaves your box but the
 * query itself.
 */
public class WebSearchTools {

	private final RestClient rest;

	private final String language;

	public WebSearchTools(String searxngUrl, String language) {
		this.rest = RestClient.builder().baseUrl(searxngUrl).build();
		this.language = language;
	}

	@Tool(description = "Search the web. Returns the top results with title, url and a snippet. Use it for news, prices, facts that change.")
	public String webSearch(@ToolParam(description = "a short, specific search query") String query) {
		Map<String, Object> body = this.rest.get()
			.uri(u -> u.path("/search")
				.queryParam("q", query)
				.queryParam("format", "json")
				.queryParam("language", this.language)
				.build())
			.retrieve()
			.body(new ParameterizedTypeReference<Map<String, Object>>() {
			});
		if (body == null || !(body.get("results") instanceof List<?> results) || results.isEmpty()) {
			return "No results for: " + query;
		}
		StringBuilder out = new StringBuilder();
		int n = 0;
		for (Object r : results) {
			if (!(r instanceof Map<?, ?> m) || n >= 5) {
				continue;
			}
			n++;
			String content = String.valueOf(m.get("content") == null ? "" : m.get("content"));
			out.append('[').append(n).append("] ").append(m.get("title")).append('\n')
				.append(m.get("url")).append('\n')
				.append(content.length() > 300 ? content.substring(0, 300) + "…" : content).append("\n\n");
		}
		return out.toString().trim();
	}

}
