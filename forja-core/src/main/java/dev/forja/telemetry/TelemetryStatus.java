package dev.forja.telemetry;

import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.opentelemetry.sdk.trace.SdkTracerProvider;

/**
 * Whether runs are traced and where to, for the Studio. Never carries the headers (keys).
 *
 * @param endpoint where the spans go, without credentials; empty when through the app's own OpenTelemetry
 * @param source {@code forja.telemetry}, {@code OTEL_EXPORTER_OTLP} or {@code app}
 */
public record TelemetryStatus(boolean enabled, String endpoint, String source, boolean captureContent,
		@JsonIgnore SdkTracerProvider provider) implements AutoCloseable {

	static TelemetryStatus off() {
		return new TelemetryStatus(false, "", "", false, null);
	}

	/** Sends what is still queued (a few seconds at most) and stops. */
	@Override
	public void close() {
		if (this.provider != null) {
			this.provider.shutdown().join(5, TimeUnit.SECONDS);
		}
	}

}
