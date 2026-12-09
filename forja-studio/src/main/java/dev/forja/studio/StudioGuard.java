package dev.forja.studio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * With {@code forja.password} set, the Studio and its API ask for it (HTTP Basic, any user
 * name). The OpenAI- and Anthropic-compatible APIs keep their own key check, so clients made
 * for those providers still work.
 *
 * <p>The routes other systems call (ask an agent, call a tool, answer an approval) also take the
 * key the way an API does, {@code Authorization: Bearer <key>} or {@code x-api-key: <key>}:
 * the client key ({@code forja.api-key}) or the password. The client key opens only those
 * routes, never the Studio.
 */
class StudioGuard extends OncePerRequestFilter {

	private final byte[] password;

	private final byte[] apiKey;

	StudioGuard(String password) {
		this(password, null);
	}

	StudioGuard(String password, String apiKey) {
		this.password = password.getBytes(StandardCharsets.UTF_8);
		this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.getBytes(StandardCharsets.UTF_8);
	}

	/** The routes made for other systems: they take a client key, not only the password. */
	static boolean forClients(String uri) {
		return uri.matches("/forja/api/agents/[^/]+/ask") || uri.startsWith("/forja/api/tools/call/")
				|| uri.equals("/forja/api/metrics/prometheus")
				|| uri.equals("/forja/api/confirmations") || uri.matches("/forja/api/confirmations/[^/]+");
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String uri = request.getRequestURI().substring(request.getContextPath().length());
		// webhooks check their own token
		return uri.startsWith("/forja/v1/") || uri.startsWith("/forja/anthropic/v1/") || uri.startsWith("/forja/hooks/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (allowed(request.getHeader("Authorization"))) {
			chain.doFilter(request, response);
			return;
		}
		String uri = request.getRequestURI().substring(request.getContextPath().length());
		if (forClients(uri) && keyed(request)) {
			chain.doFilter(request, response);
			return;
		}
		response.setHeader("WWW-Authenticate", "Basic realm=\"Forja\", charset=\"UTF-8\"");
		response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Forja asks for its password (forja.password)");
	}

	/** A key sent the way APIs send it: the password, or the client key. */
	private boolean keyed(HttpServletRequest request) {
		String auth = request.getHeader("Authorization");
		String given = auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) ? auth.substring(7).trim()
				: request.getHeader("x-api-key");
		if (given == null || given.isBlank()) {
			return false;
		}
		byte[] g = given.getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(g, this.password) || (this.apiKey != null && MessageDigest.isEqual(g, this.apiKey));
	}

	private boolean allowed(String header) {
		if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
			return false;
		}
		try {
			String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
			int colon = decoded.indexOf(':');
			byte[] given = (colon < 0 ? decoded : decoded.substring(colon + 1)).getBytes(StandardCharsets.UTF_8);
			return MessageDigest.isEqual(given, this.password);
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

}
