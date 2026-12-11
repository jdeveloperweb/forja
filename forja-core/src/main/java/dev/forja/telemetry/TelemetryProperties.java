package dev.forja.telemetry;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything under {@code forja.telemetry.*}. Off until an endpoint is set here or in the
 * standard {@code OTEL_EXPORTER_OTLP_ENDPOINT} / {@code OTEL_EXPORTER_OTLP_TRACES_ENDPOINT}.
 *
 * @param otlpEndpoint the OTLP/HTTP collector, e.g. {@code http://localhost:4318} ({@code /v1/traces} is added)
 * @param headers sent with every export, e.g. {@code Authorization} for Langfuse or Grafana Cloud
 * (or {@code OTEL_EXPORTER_OTLP_HEADERS})
 * @param serviceName the {@code service.name} of the spans (or {@code OTEL_SERVICE_NAME}, else the app name)
 * @param captureContent also send the text: the user's message, the answer, tool arguments and results.
 * Off by default: traces often leave the machine
 * @param enabled {@code false} turns telemetry off even with an endpoint
 */
@ConfigurationProperties("forja.telemetry")
public record TelemetryProperties(String otlpEndpoint, Map<String, String> headers, String serviceName,
		boolean captureContent, Boolean enabled) {

	public TelemetryProperties {
		headers = headers == null ? Map.of() : Map.copyOf(headers);
	}

}
