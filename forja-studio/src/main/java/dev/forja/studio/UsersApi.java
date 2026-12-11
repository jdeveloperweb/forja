package dev.forja.studio;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signing in and out, the people who use the Studio, the audit trail and who answered each
 * approval. Which role each route needs is in {@link AccessRules}; the sign-in routes are open.
 */
@RestController
public class UsersApi {

	private final Access access;

	private final Decisions decisions;

	private final boolean demo;

	public UsersApi(Access access, Decisions decisions, Environment env) {
		this.access = access;
		this.decisions = decisions;
		this.demo = "true".equals(env.getProperty("forja.demo", ""));
	}

	// ---- signing in ----

	/** How the Studio is protected, and who is signed in (nobody: {@code user} is null). */
	@GetMapping("/forja/api/auth/me")
	public Map<String, Object> me(HttpServletRequest request) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("mode", this.access.mode());
		out.put("demo", this.demo);
		Principal p = Principal.of(request);
		out.put("user", p == null ? null : user(p));
		out.put("roles", Users.roles());
		return out;
	}

	@PostMapping("/forja/api/auth/login")
	public ResponseEntity<Map<String, Object>> login(@RequestBody Map<String, String> body, HttpServletRequest request,
			HttpServletResponse response) {
		String name = body.getOrDefault("name", "").strip();
		String password = body.getOrDefault("password", "");
		String key = Access.ip(request) + "|" + name.toLowerCase();
		Users users = this.access.users();
		if (users.locked(key)) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.body(Map.of("error", "Too many wrong passwords: wait 15 minutes and try again"));
		}
		Optional<Principal> p = this.access.login(request, response, name, password);
		if (p.isEmpty()) {
			users.failed(key);
			this.access.audit().record(name.isEmpty() ? "?" : name, "login", "login.failed", null, null, Access.ip(request));
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Wrong name or password"));
		}
		users.succeeded(key);
		this.access.audit().record(p.get(), "login", null, null, Access.ip(request));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("mode", this.access.mode());
		out.put("user", user(p.get()));
		return ResponseEntity.ok(out);
	}

	@PostMapping("/forja/api/auth/logout")
	public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
		Principal p = Principal.of(request);
		this.access.logout(request, response);
		if (p != null && !p.via().equals("open")) {
			this.access.audit().record(p, "logout", null, null, Access.ip(request));
		}
		return Map.of("ok", true);
	}

	/** Changes your own password (the temporary one too). Body: {@code current}, {@code next}. */
	@PostMapping("/forja/api/auth/password")
	public ResponseEntity<Map<String, Object>> password(@RequestBody Map<String, String> body, HttpServletRequest request) {
		Principal p = Principal.of(request);
		if (p == null || !p.isUser()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(Map.of("error", "Only a user signed in with their own name can change their password"));
		}
		this.access.users().changePassword(p.name(), body.get("current"), body.get("next"));
		this.access.audit().record(p, "password.changed", p.name(), null, Access.ip(request));
		return ResponseEntity.ok(Map.of("ok", true));
	}

	// ---- people (admin) ----

	@GetMapping("/forja/api/users")
	public List<Users.User> users() {
		return this.access.users().list();
	}

	/**
	 * Creates a user. Body: {@code name}, {@code role}, optional {@code password} (without one, a
	 * temporary password comes back once, to be changed at the first sign-in).
	 */
	@PostMapping("/forja/api/users")
	public Map<String, Object> create(@RequestBody Map<String, String> body, HttpServletRequest request) {
		Principal p = Principal.of(request);
		Users.Created c = this.access.users().create(body.get("name"), Role.parse(body.getOrDefault("role", "viewer")),
				body.get("password"), p == null ? "local" : p.name());
		this.access.audit().record(p, "user.created", c.user().name(), c.user().role().id(), Access.ip(request));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("user", c.user());
		if (c.temporaryPassword() != null) {
			out.put("password", c.temporaryPassword());
		}
		out.put("mode", this.access.mode());
		return out;
	}

	/** Changes the role ({@code role}) or turns the account on or off ({@code active}). */
	@PutMapping("/forja/api/users/{name}")
	public Users.User update(@PathVariable String name, @RequestBody Map<String, Object> body, HttpServletRequest request) {
		Principal p = Principal.of(request);
		Users.User before = this.access.users().find(name).orElseThrow(() -> new IllegalArgumentException("No user " + name));
		Role role = body.get("role") == null ? null : Role.parse(String.valueOf(body.get("role")));
		Boolean active = body.get("active") == null ? null : Boolean.valueOf(String.valueOf(body.get("active")));
		Users.User after = this.access.users().update(name, role, active);
		if (after.role() != before.role()) {
			this.access.audit().record(p, "user.role", after.name(), after.role().id(), Access.ip(request));
		}
		if (after.active() != before.active()) {
			this.access.audit().record(p, after.active() ? "user.activated" : "user.deactivated", after.name(), null,
					Access.ip(request));
		}
		return after;
	}

	/** A new temporary password, shown once; the person picks their own at the next sign-in. */
	@PostMapping("/forja/api/users/{name}/reset")
	public Map<String, Object> reset(@PathVariable String name, HttpServletRequest request) {
		String pw = this.access.users().reset(name);
		this.access.audit().record(Principal.of(request), "user.reset", name, null, Access.ip(request));
		return Map.of("password", pw);
	}

	// ---- the audit trail (admin) ----

	/**
	 * The audit trail, newest first. Filters: {@code actor}, {@code action} (comma-separated
	 * actions or prefixes: {@code agent,flow}), {@code target}; {@code page} from 0, {@code size}.
	 */
	@GetMapping("/forja/api/audit")
	public Audit.Page audit(@RequestParam(required = false) String actor, @RequestParam(required = false) String action,
			@RequestParam(required = false) String target, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		return this.access.audit().list(actor, action, target, page, size);
	}

	// ---- who answered the approvals ----

	/** With {@code ids} (comma-separated), those decisions; without, the latest ones. */
	@GetMapping("/forja/api/decisions")
	public List<Decisions.Decision> decisions(@RequestParam(required = false) String ids,
			@RequestParam(defaultValue = "10") int limit) {
		if (ids != null && !ids.isBlank()) {
			return this.decisions.find(new ArrayList<>(Arrays.stream(ids.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList()));
		}
		return this.decisions.latest(limit);
	}

	private static Map<String, Object> user(Principal p) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("name", p.name());
		out.put("role", p.role().id());
		out.put("via", p.via());
		out.put("mustChange", p.mustChange());
		return out;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", String.valueOf(ex.getMessage())));
	}

}
