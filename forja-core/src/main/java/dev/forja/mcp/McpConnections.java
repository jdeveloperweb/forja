package dev.forja.mcp;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;

import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.DisposableBean;

import dev.forja.spec.AgentSpec.McpServer;

/**
 * Connects to the MCP servers declared by the agents, once per server, and turns their
 * tools into tool callbacks the agent loop can execute.
 */
public class McpConnections implements DisposableBean {

	private final Map<String, Connection> connections = new ConcurrentHashMap<>();

	/** The tools of a server, connecting to it on first use. */
	public List<ToolCallback> tools(McpServer server) {
		Connection connection = connect(server);
		if (connection.client() == null) {
			return List.of();
		}
		List<ToolCallback> tools = List.of(SyncMcpToolCallbackProvider.builder()
			.mcpClients(connection.client())
			.toolNamePrefixGenerator((info, tool) -> tool.name())
			.build()
			.getToolCallbacks());
		if (server.tools() == null || server.tools().isEmpty()) {
			return tools;
		}
		// Small models choose better among few tools: keep only the ones the agent asked for.
		return tools.stream().filter(t -> server.tools().contains(t.getToolDefinition().name())).toList();
	}

	public Connection connect(McpServer server) {
		Connection existing = this.connections.get(key(server));
		if (existing != null && existing.client() != null) {
			return existing;
		}
		Connection connection;
		try {
			McpSyncClient client = McpClient.sync(transport(server))
				.requestTimeout(Duration.ofSeconds(60))
				.initializationTimeout(Duration.ofSeconds(30))
				.clientInfo(new McpSchema.Implementation("forja", "0.1.0"))
				.build();
			client.initialize();
			List<String> toolNames = client.listTools().tools().stream().map(McpSchema.Tool::name).toList();
			connection = new Connection(server.name(), client, toolNames, null);
		}
		catch (RuntimeException ex) {
			connection = new Connection(server.name(), null, List.of(),
					ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
		}
		this.connections.put(key(server), connection);
		return connection;
	}

	public List<Connection> status() {
		return List.copyOf(this.connections.values());
	}

	private static McpClientTransport transport(McpServer server) {
		if ("http".equalsIgnoreCase(server.transport())) {
			return HttpClientStreamableHttpTransport.builder(server.url()).build();
		}
		ServerParameters.Builder params = ServerParameters.builder(server.command());
		if (server.args() != null) {
			params.args(server.args());
		}
		if (server.env() != null) {
			params.env(server.env());
		}
		return new StdioClientTransport(params.build(), McpJsonDefaults.getMapper());
	}

	private static String key(McpServer server) {
		return server.name() + "|" + server.transport() + "|" + server.command() + "|" + server.args() + "|"
				+ server.url();
	}

	@Override
	public void destroy() {
		this.connections.values().forEach(c -> {
			if (c.client() != null) {
				try {
					c.client().closeGracefully();
				}
				catch (RuntimeException ex) {
					// shutting down anyway
				}
			}
		});
	}

	public record Connection(String name, McpSyncClient client, List<String> tools, String error) {

		public boolean connected() {
			return this.client != null;
		}

	}

}
