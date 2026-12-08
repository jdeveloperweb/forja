package dev.forja.spec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.context.support.StaticApplicationContext;

import dev.forja.model.OllamaModels;
import dev.forja.tool.ToolCatalog;

class AgentSmithTest {

	@TempDir
	Path dir;

	AgentSpecStore specs;

	AgentSmith smith;

	static class Orders {

		@Tool(description = "Finds an order by number.")
		public String getOrder(String number) {
			return "shipped";
		}

		@Tool(description = "Cancels an order.")
		public String cancelOrder(String number) {
			return "cancelled";
		}

	}

	@BeforeEach
	void setUp() {
		StaticApplicationContext context = new StaticApplicationContext();
		context.refresh();
		ToolCatalog catalog = new ToolCatalog(context);
		catalog.register("orders", "Look up and cancel orders", new Orders());
		this.specs = new AgentSpecStore(this.dir);
		// no Ollama here: the model check is skipped when nothing answers
		this.smith = new AgentSmith(this.specs, catalog, new OllamaModels("http://127.0.0.1:9", "5m"), null);
		catalog.register("agentsmith", "Create agents", this.smith);
	}

	private static final String GOOD = """
			name: order-status
			description: Answers where a customer's order is.
			models:
			  chat: qwen2.5:7b
			instructions: |
			  You tell customers where their order is.
			  1. Call getOrder with the order number.
			  2. If they ask to cancel, call cancelOrder.
			tools: [orders]
			confirm: [cancelOrder]
			memory:
			  longTerm: false
			options:
			  mustUse: [getOrder]
			""";

	@Test
	void aGoodAgentIsReadyAndSaves() {
		assertThat(this.smith.checkAgent(GOOD)).startsWith("Ready to save: order-status.");
		assertThat(this.smith.saveAgent("```yaml\n" + GOOD + "```", null)).startsWith("Saved agents/order-status.yaml");
		assertThat(this.specs.find("order-status")).isPresent();
		assertThat(this.smith.saveAgent(GOOD, null)).contains("already exists");
		assertThat(this.smith.saveAgent(GOOD, true)).startsWith("Updated");
	}

	@Test
	void unknownPartsAreProblemsAndNothingIsSaved() {
		String bad = GOOD.replace("tools: [orders]", "tools: [getOrder, crm]")
			.replace("confirm: [cancelOrder]", "confirm: [sendEmail]");
		String report = this.smith.checkAgent(bad);
		assertThat(report).contains("getOrder is a function; put its toolset orders instead")
			.contains("crm does not exist")
			.contains("confirm: sendEmail is not a function");
		assertThat(this.smith.saveAgent(bad, null)).startsWith("Not saved.");
		assertThat(this.specs.find("order-status")).isEmpty();
	}

	@Test
	void actionsWithoutApprovalAreFlagged() {
		String report = this.smith.checkAgent(GOOD.replace("confirm: [cancelOrder]\n", ""));
		assertThat(report).startsWith("Ready to save").contains("cancelOrder seems to change something");
	}

	@Test
	void approvingALookupIsAProblem() {
		assertThat(this.smith.checkAgent(GOOD.replace("confirm: [cancelOrder]", "confirm: [cancelOrder, getOrder]")))
			.contains("getOrder only reads or calculates");
	}

	@Test
	void brokenYamlAndMissingPartsAreExplained() {
		assertThat(this.smith.checkAgent("name: [x")).contains("does not load");
		assertThat(this.smith.checkAgent("name: x\nmodels:\n  chat: qwen2.5:7b\n")).contains("description is missing")
			.contains("instructions are missing");
		assertThat(this.smith.checkAgent(GOOD.replace("tools: [orders]", "tools: [orders, agentsmith]"))).contains("agentsmith is only for this agent");
	}

	@Test
	void theGuideAndListsLeaveTheSmithOut() {
		assertThat(this.smith.agentGuide()).contains("ONE responsibility");
		assertThat(this.smith.listToolsets()).contains("orders").contains("getOrder").doesNotContain("agentsmith");
	}

}
