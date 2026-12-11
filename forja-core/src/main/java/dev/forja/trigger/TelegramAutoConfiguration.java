package dev.forja.trigger;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import dev.forja.config.ForjaAutoConfiguration;
import dev.forja.run.AgentRunner;
import dev.forja.secret.Secrets;

/**
 * Telegram bots for the triggers that have {@code telegram}. {@code forja.telegram.api-url} points
 * at another Bot API server (a local one, or a test double); {@code forja.telegram.enabled=false}
 * keeps every bot off.
 */
@AutoConfiguration(after = ForjaAutoConfiguration.class)
@ConditionalOnProperty(name = "forja.telegram.enabled", havingValue = "true", matchIfMissing = true)
public class TelegramAutoConfiguration {

	@Bean(destroyMethod = "close")
	TelegramBots forjaTelegramBots(Triggers triggers, AgentRunner runner, Secrets secrets, Environment env) {
		TelegramBots bots = new TelegramBots(triggers, TelegramBots.Brain.of(runner), secrets,
				env.getProperty("forja.telegram.api-url", TelegramClient.DEFAULT_API_URL), env.getProperty("forja.public-url", ""));
		bots.start();
		return bots;
	}

}
