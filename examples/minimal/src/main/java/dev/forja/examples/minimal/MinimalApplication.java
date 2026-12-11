package dev.forja.examples.minimal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.Agents;

/**
 * An agent inside a plain Spring Boot app: {@code agents/helper.yaml} plus this controller.
 *
 * <pre>
 * curl -s localhost:8080/help -H 'Content-Type: text/plain' -d 'How do I reset my password?'
 * </pre>
 */
@SpringBootApplication
public class MinimalApplication {

	public static void main(String[] args) {
		SpringApplication.run(MinimalApplication.class, args);
	}

	@RestController
	static class HelpController {

		private final Agents agents;

		HelpController(Agents agents) {
			this.agents = agents;
		}

		/** {@code ?user=} keeps a conversation per user; without it each question stands alone. */
		@PostMapping("/help")
		String help(@RequestBody String question, @RequestParam(required = false) String user) {
			return this.agents.ask("helper", user, question);
		}

	}

}
