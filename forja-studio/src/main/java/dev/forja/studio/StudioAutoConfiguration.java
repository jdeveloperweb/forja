package dev.forja.studio;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import dev.forja.config.ForjaAutoConfiguration;

/**
 * The Studio comes up with the application, at {@code /forja}. Turn it off with
 * {@code forja.studio.enabled=false}.
 */
@AutoConfiguration(after = ForjaAutoConfiguration.class)
@ConditionalOnProperty(name = "forja.studio.enabled", havingValue = "true", matchIfMissing = true)
@Import({ StudioApi.class, KitApi.class, OpenAiCompatApi.class })
public class StudioAutoConfiguration {

	@Bean
	WebMvcConfigurer forjaStudioPages() {
		return new WebMvcConfigurer() {
			@Override
			public void addViewControllers(ViewControllerRegistry registry) {
				registry.addRedirectViewController("/forja", "/forja/");
				registry.addViewController("/forja/").setViewName("forward:/forja/index.html");
			}
		};
	}

}
