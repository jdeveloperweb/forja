package dev.forja.studio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

/**
 * Who may do what in the Studio API, and the audit trail of what they did.
 *
 * <p>Who: see {@link Access} (open, single password, or users with roles). What: each route asks
 * for a {@link Role}, from the table in {@link AccessRules}; a request without it gets a 403
 * that says which role it needs. The Studio's own files are served to anyone: the login screen
 * lives there, and nothing in them is private.
 *
 * <p>The routes other systems call (ask an agent, call a tool, answer an approval, metrics) also
 * take the key the way an API does, {@code Authorization: Bearer <key>} or {@code x-api-key: <key>}:
 * the client key ({@code forja.api-key}) or the master password. The client key opens only those
 * routes, never the Studio. The OpenAI- and Anthropic-compatible APIs and the webhooks check their
 * own keys; they only pass through here to be written in the audit trail.
 */
class StudioGuard extends OncePerRequestFilter {

	/** Sent by the Studio's own calls: a 401 then shows the login screen, not the browser's box. */
	static final String STUDIO_HEADER = "X-Forja-Studio";

	private final Access access;

	StudioGuard(Access access) {
		this.access = access;
	}

	/** The routes made for other systems: they take a client key, not only a person. */
	static boolean forClients(String uri) {
		return uri.matches("/forja/api/agents/[^/]+/ask") || uri.startsWith("/forja/api/tools/call/")
				|| uri.equals("/forja/api/metrics/prometheus")
				|| uri.equals("/forja/api/confirmations") || uri.matches("/forja/api/confirmations/[^/]+");
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !path(request).startsWith("/forja/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String uri = path(request);
		// they check their own key or token: here they are only written down
		if (uri.startsWith("/forja/v1/") || uri.startsWith("/forja/anthropic/v1/") || uri.startsWith("/forja/hooks/")) {
			Principal who = uri.startsWith("/forja/hooks/")
					? Principal.trigger(uri.substring("/forja/hooks/".length()), "webhook") : Principal.api();
			pass(request, response, chain, uri, who);
			return;
		}
		if (!uri.startsWith("/forja/api/")) {
			chain.doFilter(request, response);
			return;
		}
		Principal who = this.access.resolve(request);
		if (uri.startsWith("/forja/api/auth/")) {
			// signing in, out, and "who am I" answer for themselves
			if (who != null) {
				request.setAttribute(Principal.ATTRIBUTE, who);
			}
			chain.doFilter(request, response);
			return;
		}
		String key = bearer(request);
		if (forClients(uri) && key != null && !key.isBlank()
				&& (who == null ? this.access.isClientKey(key) : who.via().equals("open"))) {
			pass(request, response, chain, uri, Principal.api());
			return;
		}
		if (who == null) {
			if (request.getHeader(STUDIO_HEADER) == null) {
				response.setHeader("WWW-Authenticate", "Basic realm=\"Forja\", charset=\"UTF-8\"");
			}
			error(response, HttpServletResponse.SC_UNAUTHORIZED, "{\"error\":\"Sign in first\",\"login\":true}");
			return;
		}
		if (who.mustChange()) {
			error(response, HttpServletResponse.SC_FORBIDDEN,
					"{\"error\":\"Choose a new password first: this one was temporary\",\"code\":\"password-change\"}");
			return;
		}
		Role need = AccessRules.required(request.getMethod(), uri);
		if (!who.role().atLeast(need)) {
			error(response, HttpServletResponse.SC_FORBIDDEN, "{\"error\":\"Your role (" + who.role().id()
					+ ") cannot do this: it needs " + need.id() + "\",\"role\":\"" + who.role().id() + "\",\"need\":\""
					+ need.id() + "\"}");
			return;
		}
		pass(request, response, chain, uri, who);
	}

	/** Lets the request through, then writes what it changed in the audit trail. */
	private void pass(HttpServletRequest request, HttpServletResponse response, FilterChain chain, String uri,
			Principal who) throws ServletException, IOException {
		request.setAttribute(Principal.ATTRIBUTE, who);
		boolean readsBody = request.getMethod().equals("POST") && (uri.equals("/forja/api/run")
				|| uri.startsWith("/forja/v1/") || uri.startsWith("/forja/anthropic/v1/"));
		HttpServletRequest req = readsBody ? new ContentCachingRequestWrapper(request, 4096) : request;
		chain.doFilter(req, response);
		String method = request.getMethod();
		if (response.getStatus() >= 400 || method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS")) {
			return;
		}
		try {
			String body = req instanceof ContentCachingRequestWrapper w
					? new String(w.getContentAsByteArray(), StandardCharsets.UTF_8) : null;
			Audit.Entry e = this.access.audit().describe(method, uri, request.getParameterMap(), body);
			if (e != null) {
				this.access.audit().record(who, e.action(), e.target(), e.detail(), Access.ip(request));
			}
		}
		catch (RuntimeException ex) {
			logger.warn("Could not write the audit trail for " + uri, ex);
		}
	}

	private static String bearer(HttpServletRequest request) {
		String auth = request.getHeader("Authorization");
		return auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) ? auth.substring(7).trim()
				: request.getHeader("x-api-key");
	}

	private static void error(HttpServletResponse response, int status, String json) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json");
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(json);
	}

	private static String path(HttpServletRequest request) {
		return request.getRequestURI().substring(request.getContextPath().length());
	}

}
