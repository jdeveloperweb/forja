package dev.forja.studio;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.forja.telemetry.TelemetryStatus;

/** Whether runs are traced in OpenTelemetry, and where to: never the headers (keys). */
@RestController
public class TelemetryApi {

	private final TelemetryStatus status;

	public TelemetryApi(TelemetryStatus status) {
		this.status = status;
	}

	@GetMapping("/forja/api/telemetry")
	public TelemetryStatus telemetry() {
		return this.status;
	}

}
