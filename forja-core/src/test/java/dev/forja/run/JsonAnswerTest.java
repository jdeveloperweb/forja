package dev.forja.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class JsonAnswerTest {

	private static final Map<String, Object> INVOICE = Map.of("type", "object", "required", List.of("number", "total", "items"),
			"properties", Map.of("number", Map.of("type", "string"), "total", Map.of("type", "number", "minimum", 0), "status",
					Map.of("enum", List.of("paid", "open")), "items",
					Map.of("type", "array", "minItems", 1, "items", Map.of("type", "object", "required", List.of("name")))));

	@Test
	void findsJsonInAFenceInTextOrAlone() {
		assertThat(JsonAnswer.find("Aqui:\n```json\n{\"a\": 1}\n```\nPronto.").get("a").asInt()).isEqualTo(1);
		assertThat(JsonAnswer.find("{\"a\": 2}").get("a").asInt()).isEqualTo(2);
		assertThat(JsonAnswer.find("O resultado é {\"a\": 3} e só.").get("a").asInt()).isEqualTo(3);
		assertThat(JsonAnswer.find("[1, 2]").size()).isEqualTo(2);
		assertThat(JsonAnswer.find("sem json aqui")).isNull();
	}

	@Test
	void aMatchingAnswerHasNoProblems() {
		var json = JsonAnswer.find("{\"number\": \"123\", \"total\": 10.5, \"status\": \"paid\", \"items\": [{\"name\": \"x\"}]}");
		assertThat(JsonAnswer.check(json, INVOICE)).isEmpty();
	}

	@Test
	void eachProblemIsNamedWithItsPath() {
		var json = JsonAnswer.find("{\"number\": 123, \"total\": -1, \"status\": \"late\", \"items\": [{}]}");
		assertThat(JsonAnswer.check(json, INVOICE)).containsExactlyInAnyOrder("$.number should be string, got 123",
				"$.total should be at least 0", "$.status should be one of [\"paid\",\"open\"], got \"late\"",
				"$.items[0].name is missing");
		assertThat(JsonAnswer.check(JsonAnswer.find("{\"total\": 1}"), INVOICE)).contains("$.number is missing", "$.items is missing");
	}

}
