package dev.forja.telemetry;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporterBuilder;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;

import dev.forja.config.ForjaAutoConfiguration;
import dev.forja.run.AgentRunner;

/**
 * OpenTelemetry traces of every run, off by default. On with {@code forja.telemetry.otlp-endpoint}
 * or the standard {@code OTEL_EXPORTER_OTLP_*} variables; when the application already has an
 * {@link OpenTelemetry} bean (Spring Boot's OpenTelemetry starter), the spans go through it.
 */
@AutoConfiguration(after = ForjaAutoConfiguration.class)
@EnableConfigurationProperties(TelemetryProperties.class)
public class ForjaTelemetryAutoConfiguration {

	private static final Log log = LogFactory.getLog(ForjaTelemetryAutoConfiguration.class);

	@Bean(destroyMethod = "close")
	TelemetryStatus forjaTelemetry(TelemetryProperties props, Environment env, ObjectProvider<OpenTelemetry> app,
			AgentRunner runner) {
		if (Boolean.FALSE.equals(props.enabled()) || "true".equalsIgnoreCase(env.getProperty("OTEL_SDK_DISABLED", ""))
				|| "none".equalsIgnoreCase(env.getProperty("OTEL_TRACES_EXPORTER", ""))) {
			return TelemetryStatus.off();
		}
		String endpoint = tracesEndpoint(props, env);
		if (endpoint == null) {
			OpenTelemetry existing = app.getIfAvailable();
			if (existing == null) {
				return TelemetryStatus.off();
			}
			runner.addListener(new ForjaTelemetry(existing.getTracer("dev.forja"), props.captureContent()));
			return new TelemetryStatus(true, "", "app", props.captureContent(), null);
		}
		Map<String, String> headers = new LinkedHashMap<>(headers(env.getProperty("OTEL_EXPORTER_OTLP_HEADERS", "")));
		headers.putAll(props.headers());
		String service = first(props.serviceName(), env.getProperty("OTEL_SERVICE_NAME"),
				env.getProperty("spring.application.name"), "forja");
		SdkTracerProvider provider = tracerProvider(endpoint, headers, service);
		runner.addListener(new ForjaTelemetry(provider.get("dev.forja"), props.captureContent()));
		log.info("Forja telemetry on: traces go to " + display(endpoint)
				+ (props.captureContent() ? " (with the text of messages)" : ""));
		return new TelemetryStatus(true, display(endpoint),
				props.otlpEndpoint() != null && !props.otlpEndpoint().isBlank() ? "forja.telemetry" : "OTEL_EXPORTER_OTLP",
				props.captureContent(), provider);
	}

	/**
	 * The SDK, exporting in the background: spans wait in a bounded queue and an export that
	 * fails is dropped, so a collector that is down never slows or breaks a run.
	 */
	static SdkTracerProvider tracerProvider(String endpoint, Map<String, String> headers, String service) {
		OtlpHttpSpanExporterBuilder exporter = OtlpHttpSpanExporter.builder()
			.setEndpoint(endpoint)
			.setTimeout(Duration.ofSeconds(5))
			.setConnectTimeout(Duration.ofSeconds(3));
		headers.forEach(exporter::addHeader);
		return SdkTracerProvider.builder()
			.setResource(Resource.getDefault()
				.merge(Resource.create(Attributes.of(AttributeKey.stringKey("service.name"), service))))
			.addSpanProcessor(BatchSpanProcessor.builder(exporter.build())
				.setScheduleDelay(Duration.ofSeconds(2))
				.setMaxQueueSize(4096)
				.setExporterTimeout(Duration.ofSeconds(10))
				.build())
			.build();
	}

	/** {@code forja.telemetry.otlp-endpoint} (a base: /v1/traces is added), else the OTEL_* variables. */
	static String tracesEndpoint(TelemetryProperties props, Environment env) {
		String base = props.otlpEndpoint();
		if (base == null || base.isBlank()) {
			String traces = env.getProperty("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT");
			if (traces != null && !traces.isBlank()) {
				return traces.strip();
			}
			base = env.getProperty("OTEL_EXPORTER_OTLP_ENDPOINT");
		}
		if (base == null || base.isBlank()) {
			return null;
		}
		base = base.strip().replaceAll("/+$", "");
		return base.endsWith("/v1/traces") ? base : base + "/v1/traces";
	}

	/** {@code OTEL_EXPORTER_OTLP_HEADERS}: {@code key=value,key2=value2}, values URL-encoded. */
	static Map<String, String> headers(String spec) {
		Map<String, String> out = new LinkedHashMap<>();
		for (String pair : spec.split(",")) {
			int eq = pair.indexOf('=');
			if (eq > 0) {
				out.put(pair.substring(0, eq).strip(),
						URLDecoder.decode(pair.substring(eq + 1).strip(), StandardCharsets.UTF_8));
			}
		}
		return out;
	}

	/** Where traces go, without credentials or a query string. */
	static String display(String endpoint) {
		try {
			URI u = URI.create(endpoint);
			return u.getScheme() + "://" + u.getHost() + (u.getPort() < 0 ? "" : ":" + u.getPort())
					+ (u.getPath() == null ? "" : u.getPath());
		}
		catch (RuntimeException ex) {
			return "(invalid address)";
		}
	}

	private static String first(String... values) {
		for (String v : values) {
			if (v != null && !v.isBlank()) {
				return v.strip();
			}
		}
		return "";
	}

}
