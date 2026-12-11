package dev.forja.studio;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The public demo ({@code forja.demo=true}): every page and every saved run can be seen, nothing
 * can be saved, deleted or run. Reads pass; any other method on Forja's routes gets a 403 that
 * says why.
 */
class DemoGuard extends OncePerRequestFilter {

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String uri = request.getRequestURI().substring(request.getContextPath().length());
		return !uri.startsWith("/forja/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String method = request.getMethod();
		String uri = request.getRequestURI().substring(request.getContextPath().length());
		// the YAML preview only shows what an edit would look like: nothing is saved
		boolean preview = uri.equals("/forja/api/agents/preview") || uri.equals("/forja/api/agents/parse")
				|| uri.startsWith("/forja/api/auth/"); // signing in and out changes no agent
		if (method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS") || preview) {
			chain.doFilter(request, response);
			return;
		}
		response.setStatus(HttpServletResponse.SC_FORBIDDEN);
		response.setContentType("application/json");
		response.getWriter().write("{\"error\":\"This is a read-only demo: install Forja to build and run agents (github.com/jdeveloperweb/forja)\"}");
	}

}
