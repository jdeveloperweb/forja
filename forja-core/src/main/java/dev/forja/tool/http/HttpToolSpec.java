package dev.forja.tool.http;

import java.util.List;
import java.util.Map;

/**
 * A tool made without code: one call to an HTTP API, described in a YAML file. Templates
 * take the arguments the model chose as {@code {{name}}} and secrets as
 * {@code {{secret:NAME}}}.
 *
 * <pre>
 * name: weather
 * description: Current weather at a place, from Open-Meteo
 * method: GET
 * url: https://api.open-meteo.com/v1/forecast?latitude={{latitude}}&amp;longitude={{longitude}}&amp;current=temperature_2m
 * params:
 *   - name: latitude
 *     type: number
 *     description: Latitude of the place
 * pick: current
 * </pre>
 *
 * @param name the toolset name an agent lists in {@code tools}, and the tool the model calls
 * @param description what the tool does: the model reads it to decide when to call it
 * @param method GET, POST, PUT, PATCH or DELETE
 * @param url the address, with {@code {{param}}} placeholders (their values are URL-encoded)
 * @param headers request headers, templates too ({@code Authorization: Bearer {{secret:MY_KEY}}})
 * @param body the request body template; empty on POST/PUT/PATCH sends the arguments as JSON
 * @param params the arguments the model must give
 * @param pick a path into a JSON answer to keep only that part ({@code current} or {@code items.0.title})
 * @param maxChars the most characters of the answer the model reads (default 4000)
 * @param timeoutSeconds how long to wait for the API (default 20)
 */
public record HttpToolSpec(String name, String description, String method, String url, Map<String, String> headers,
		String body, List<Param> params, String pick, Integer maxChars, Integer timeoutSeconds) {

	public HttpToolSpec {
		method = method == null || method.isBlank() ? "GET" : method.strip().toUpperCase(java.util.Locale.ROOT);
		headers = headers == null ? Map.of() : headers;
		params = params == null ? List.of() : params;
		maxChars = maxChars == null || maxChars <= 0 ? 4000 : maxChars;
		timeoutSeconds = timeoutSeconds == null || timeoutSeconds <= 0 ? 20 : timeoutSeconds;
	}

	/**
	 * One argument.
	 *
	 * @param type string, number, integer or boolean
	 * @param example a value used when trying the tool in the Studio
	 */
	public record Param(String name, String type, String description, Boolean required, String example) {

		public Param {
			type = type == null || type.isBlank() ? "string" : type;
			required = required == null ? Boolean.TRUE : required;
		}

	}

}
