package dev.forja.examples.assistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.RedirectView;

/**
 * Run it, then open http://localhost:8080 — the Forja Studio comes up with the app.
 */
@SpringBootApplication
public class AssistantApplication {

	public static void main(String[] args) {
		SpringApplication.run(AssistantApplication.class, args);
	}

	@RestController
	static class Home {

		@GetMapping("/")
		RedirectView home() {
			return new RedirectView("/forja/");
		}

	}

}
