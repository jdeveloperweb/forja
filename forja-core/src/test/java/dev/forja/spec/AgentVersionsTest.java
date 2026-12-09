package dev.forja.spec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.forja.config.ForjaDatabase;
import dev.forja.model.ModelProfiles;

class AgentVersionsTest {

	@TempDir
	Path dir;

	private static final String A1 = "name: helper\nmodels:\n  chat: qwen2.5:3b\ninstructions: v1\n";

	@Test
	void savesKeepVersionsAndClientsGetThePublishedOne() {
		ForjaDatabase db = new ForjaDatabase(this.dir.resolve("data"));
		AgentSpecStore specs = new AgentSpecStore(this.dir.resolve("agents"));
		AgentVersions versions = new AgentVersions(db.jdbc(), specs);
		specs.onSave(versions::record);

		specs.save(specs.parse(A1));
		specs.save(specs.parse(A1)); // same YAML: no new version
		assertThat(versions.list("helper")).hasSize(1);
		// nothing published yet: clients get the draft
		assertThat(versions.forClients("helper").instructions()).isEqualTo("v1");

		versions.publish("helper", null, "first");
		specs.save(specs.parse(A1.replace("v1", "v2")));
		assertThat(versions.list("helper")).hasSize(2);
		assertThat(versions.published("helper").orElseThrow().version()).isEqualTo(1);
		// the draft changed, production did not
		assertThat(specs.get("helper").instructions()).isEqualTo("v2");
		assertThat(versions.forClients("helper").instructions()).isEqualTo("v1");

		versions.publish("helper", 2, null);
		assertThat(versions.forClients("helper").instructions()).isEqualTo("v2");
		versions.restore("helper", 1);
		assertThat(specs.get("helper").instructions()).isEqualTo("v1");
		assertThat(versions.list("helper")).hasSize(3);
		versions.unpublish("helper");
		assertThat(versions.published("helper")).isEmpty();
	}

	@Test
	void aModelProfileWinsOnTheWindow() {
		ModelProfiles profiles = new ModelProfiles(new ForjaDatabase(this.dir.resolve("data2")).jdbc());
		assertThat(profiles.contextWindow("qwen2.5:7b", 4096)).isEqualTo(4096);
		profiles.save("qwen2.5:7b", new ModelProfiles.Profile(8192, null, "24h", "bom com ferramentas"));
		assertThat(profiles.contextWindow("qwen2.5:7b", 4096)).isEqualTo(8192);
		assertThat(profiles.find("qwen2.5:7b").orElseThrow().keepAlive()).isEqualTo("24h");
		profiles.save("qwen2.5:7b", new ModelProfiles.Profile(null, null, null, null));
		assertThat(profiles.find("qwen2.5:7b")).isEmpty();
	}

}
