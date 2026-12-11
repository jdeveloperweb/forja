package dev.forja.studio;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Who is behind a request, as the {@link StudioGuard} found out.
 *
 * @param name the user name; {@code admin} for the master password, {@code api} for the client
 * key, {@code local} when the Studio has no login at all, {@code trigger:<name>} for a webhook
 * @param role what they may do
 * @param via how they got in: {@code session}, {@code basic}, {@code password}, {@code api-key},
 * {@code open}, {@code webhook} or {@code schedule}
 * @param mustChange signed in with a temporary password that has to be replaced first
 */
public record Principal(String name, Role role, String via, boolean mustChange) {

	static final String ATTRIBUTE = "forja.principal";

	static Principal local() {
		return new Principal("local", Role.ADMIN, "open", false);
	}

	static Principal master(String via) {
		return new Principal("admin", Role.ADMIN, via, false);
	}

	static Principal api() {
		return new Principal("api", Role.EDITOR, "api-key", false);
	}

	static Principal trigger(String name, String via) {
		return new Principal("trigger:" + name, Role.EDITOR, via, false);
	}

	/** A person with an account, as opposed to the master password, a key or an open Studio. */
	public boolean isUser() {
		return this.via.equals("session") || this.via.equals("basic");
	}

	static Principal of(HttpServletRequest request) {
		return request.getAttribute(ATTRIBUTE) instanceof Principal p ? p : null;
	}

	/** The principal of the request being served on this thread, or {@code null} outside one. */
	public static Principal current() {
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		return attributes != null && attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof Principal p
				? p : null;
	}

}
