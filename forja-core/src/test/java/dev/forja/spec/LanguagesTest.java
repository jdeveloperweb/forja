package dev.forja.spec;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LanguagesTest {

	@Test
	void portuguese() {
		assertThat(Languages.detect("escreve um hello word em java")).isEqualTo("Brazilian Portuguese");
		assertThat(Languages.detect("Quanto é 250 dólares em reais?")).isEqualTo("Brazilian Portuguese");
		assertThat(Languages.detect("faz uma função que valida CPF")).isEqualTo("Brazilian Portuguese");
		assertThat(Languages.detect("Que horas são em Tóquio, e quantos dias faltam para o Natal?")).isEqualTo("Brazilian Portuguese");
	}

	@Test
	void englishAndSpanish() {
		assertThat(Languages.detect("write a hello world in java")).isEqualTo("English");
		assertThat(Languages.detect("How much is 250 dollars in reais?")).isEqualTo("English");
		assertThat(Languages.detect("¿Cómo escribo una función en Java?")).isEqualTo("Spanish");
	}

	@Test
	void cannotTell() {
		assertThat(Languages.detect("")).isNull();
		assertThat(Languages.detect("CPF 529.982.247-25")).isNull();
	}

	@Test
	void ruleNamesTheLanguage() {
		AgentSpec spec = new AgentSpec("x", null, null, "Be helpful.", "auto", null, null, null, null, null, null, null);
		assertThat(spec.languageRule("escreve um hello word em java")).contains("Always answer in Brazilian Portuguese");
		assertThat(spec.languageRule("CPF 529.982.247-25")).contains("same language as the user's last message");
	}

}
