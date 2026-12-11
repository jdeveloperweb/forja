package dev.forja.studio;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import dev.forja.config.ForjaAutoConfiguration;

/**
 * The Studio comes up with the application, at {@code /forja}. Turn it off with
 * {@code forja.studio.enabled=false}; protect it with {@code forja.password}.
 */
@AutoConfiguration(after = ForjaAutoConfiguration.class)
@ConditionalOnProperty(name = "forja.studio.enabled", havingValue = "true", matchIfMissing = true)
@Import({ StudioApi.class, KitApi.class, ScriptApi.class, OpenAiCompatApi.class, AnthropicCompatApi.class, OpsApi.class, PlayApi.class, ReplayApi.class, BenchApi.class })
public class StudioAutoConfiguration {

	private static final Log log = LogFactory.getLog(StudioAutoConfiguration.class);

	@Bean
	WebMvcConfigurer forjaStudioPages() {
		return new WebMvcConfigurer() {
			@Override
			public void addViewControllers(ViewControllerRegistry registry) {
				registry.addRedirectViewController("/", "/forja/");
				registry.addRedirectViewController("/forja", "/forja/");
				registry.addViewController("/forja/").setViewName("forward:/forja/index.html");
			}
		};
	}

	@Bean
	@ConditionalOnExpression("'${forja.password:}' != ''")
	FilterRegistrationBean<StudioGuard> forjaStudioGuard(@Value("${forja.password}") String password,
			@Value("${forja.api-key:}") String apiKey) {
		FilterRegistrationBean<StudioGuard> bean = new FilterRegistrationBean<>(new StudioGuard(password, apiKey));
		bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
		return bean;
	}

	/**
	 * {@code forja.demo=true}: a public demo anyone can look around in. Everything can be read,
	 * nothing can be changed or run, so a demo never fills the model queue.
	 */
	@Bean
	@ConditionalOnProperty(name = "forja.demo", havingValue = "true")
	FilterRegistrationBean<DemoGuard> forjaDemoGuard() {
		FilterRegistrationBean<DemoGuard> bean = new FilterRegistrationBean<>(new DemoGuard());
		bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
		return bean;
	}

	/** Says where everything is once the app is up: the Studio, the Playground and the API. */
	@Bean
	ApplicationListener<ApplicationReadyEvent> forjaStudioBanner(Environment env) {
		return (event) -> {
			String base = env.getProperty("forja.public-url", "");
			if (base.isBlank()) {
				base = "http://localhost:" + env.getProperty("local.server.port", env.getProperty("server.port", "8080"));
			}
			base = base.replaceAll("/+$", "");
			boolean locked = !env.getProperty("forja.password", "").isBlank();
			log.info("""

					  Forja is up
					    Studio       %s/forja/
					    New agent    %s/forja/#/agent/new
					    Playground   %s/forja/#/play
					    OpenAI API   %s/forja/v1
					    Claude API   %s/forja/anthropic
					    Password     %s
					""".formatted(base, base, base, base, base, locked ? "on (forja.password)" : "off: anyone who reaches this port can use it"));
		};
	}

}
