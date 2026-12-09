package dev.forja.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TriggersTest {

	@TempDir
	Path dir;

	@Test
	void savesSchedulesAndWebhooksWithATokenEach() {
		try (Triggers triggers = new Triggers(this.dir, null)) {
			Triggers.Trigger daily = triggers.save(new Triggers.Trigger("daily", null, "assistant", null, "0 0 8 * * MON-FRI",
					"Resumo de {{date}}", null, null));
			assertThat(daily.webhook()).isFalse();
			assertThat(daily.token()).hasSize(36);
			assertThat(triggers.next(daily)).isPresent();

			Triggers.Trigger hook = triggers.save(new Triggers.Trigger("new-ticket", null, null, "triage", null, "{{body}}", true, null));
			assertThat(hook.webhook()).isTrue();
			assertThat(hook.target()).isEqualTo("flow:triage");
			assertThat(triggers.next(hook)).isEmpty();

			assertThat(triggers.list()).extracting(Triggers.Trigger::name).containsExactly("daily", "new-ticket");
			// saving again keeps the token
			assertThat(triggers.save(daily).token()).isEqualTo(daily.token());
			triggers.delete("daily");
			assertThat(triggers.find("daily")).isEmpty();
		}
	}

	@Test
	void refusesWhatCannotRun() {
		try (Triggers triggers = new Triggers(this.dir, null)) {
			assertThatThrownBy(() -> triggers.save(new Triggers.Trigger("x", null, null, null, null, null, null, null)))
				.hasMessageContaining("agent or a flow");
			assertThatThrownBy(() -> triggers.save(new Triggers.Trigger("x", null, "a", null, "todo dia", null, null, null)))
				.hasMessageContaining("not a valid cron");
			assertThatThrownBy(() -> triggers.save(new Triggers.Trigger("X Y", null, "a", null, null, null, null, null)))
				.hasMessageContaining("lowercase");
		}
	}

	@Test
	void fillsTheText() {
		assertThat(Triggers.fill("Novo chamado: {{body}}", "impressora quebrou")).isEqualTo("Novo chamado: impressora quebrou");
		assertThat(Triggers.fill("Hoje é {{date}}", null)).matches("Hoje é \\d{4}-\\d{2}-\\d{2}");
	}

}
