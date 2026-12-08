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
 */
class StudioGuard extends OncePerRequestFilter {

	private final byte[] password;

	StudioGuard(String password) {
		this.password = password.getBytes(StandardCharsets.UTF_8);
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String uri = request.getRequestURI().substring(request.getContextPath().length());
		return uri.startsWith("/forja/v1/") || uri.startsWith("/forja/anthropic/v1/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (allowed(request.getHeader("Authorization"))) {
			chain.doFilter(request, response);
			return;
		}
		response.setHeader("WWW-Authenticate", "Basic realm=\"Forja\", charset=\"UTF-8\"");
		response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Forja asks for its password (forja.password)");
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
