package dev.forja.studio;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Which role each route of the Studio API asks for, in one table. The first rule that matches
 * wins; a route no rule names asks for {@link Role#VIEWER} to read (GET) and {@link Role#EDITOR}
 * to change anything, so a new route is never open to a viewer by mistake.
 *
 * <p>The routes made for other systems ({@link StudioGuard#forClients}) also take the client
 * key, which is not a person and is not checked here.
 */
final class AccessRules {

	record Rule(String methods, Pattern path, Role role) {

		boolean matches(String method, String uri) {
			return (this.methods.equals("*") || (" " + this.methods + " ").contains(" " + method + " "))
					&& this.path.matcher(uri).matches();
		}

	}

	private static Rule rule(String methods, String path, Role role) {
		return new Rule(methods, Pattern.compile("/forja/api" + path), role);
	}

	/** The table: method(s), path under /forja/api (a regex), the least role. */
	static final List<Rule> RULES = List.of(
			// people, the audit trail: admin only, even to read
			rule("*", "/users(/.*)?", Role.ADMIN),
			rule("*", "/audit(/.*)?", Role.ADMIN),
			// keys and hosted providers: they spend money and reach outside
			rule("PUT DELETE POST", "/secrets(/.*)?", Role.ADMIN),
			rule("PUT DELETE POST", "/providers(/.*)?", Role.ADMIN),
			// putting a version in production (or taking it out)
			rule("POST", "/agents/[^/]+/(publish|unpublish)", Role.ADMIN),
			// many things at once, or code from the internet; wiping history
			rule("POST", "/bundle(/from-url)?", Role.ADMIN),
			rule("DELETE", "/data/.*", Role.ADMIN),
			// answering the actions that wait for a human "yes"
			rule("POST", "/confirmations/[^/]+", Role.APPROVER),
			rule("POST", "/approvals/[^/]+", Role.APPROVER),
			// look, do not touch: previews and checks change nothing
			rule("POST", "/agents/(preview|parse)", Role.VIEWER),
			rule("POST", "/tools/(preview|parse)", Role.VIEWER),
			rule("POST", "/scripts/check", Role.VIEWER),
			// everything else: reading is for everyone, changing is for editors
			rule("GET HEAD OPTIONS", ".*", Role.VIEWER),
			rule("*", ".*", Role.EDITOR));

	private AccessRules() {
	}

	/** The least role a request needs. {@code uri} is the path without the context path. */
	static Role required(String method, String uri) {
		for (Rule r : RULES) {
			if (r.matches(method, uri)) {
				return r.role();
			}
		}
		return Role.ADMIN;
	}

}
