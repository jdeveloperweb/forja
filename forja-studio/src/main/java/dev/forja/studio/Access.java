package dev.forja.studio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * How someone proves who they are, in one place for the {@link StudioGuard} and the sign-in
 * routes. Three ways the Studio can be:
 * <ul>
 * <li>{@code open}: no users and no {@code forja.password}, as it always was on a laptop:
 * anyone who reaches the port is the {@code local} admin;</li>
 * <li>{@code password}: only {@code forja.password}: the password alone signs in, as admin;</li>
 * <li>{@code users}: at least one user: sign in with name and password. {@code forja.password}
 * keeps working as the master key (admin), so an update never locks anyone out.</li>
 * </ul>
 */
public class Access {

	static final String COOKIE = "forja_session";

	private final byte[] password;

	private final byte[] apiKey;

	private final Users users;

	private final Audit audit;

	public Access(String password, String apiKey, Users users, Audit audit) {
		this.password = password == null || password.isBlank() ? null : password.getBytes(StandardCharsets.UTF_8);
		this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.getBytes(StandardCharsets.UTF_8);
		this.users = users;
		this.audit = audit;
	}

	public Users users() {
		return this.users;
	}

	public Audit audit() {
		return this.audit;
	}

	public String mode() {
		return this.users.any() ? "users" : this.password != null ? "password" : "open";
	}

	boolean hasPassword() {
		return this.password != null;
	}

	boolean isMaster(String given) {
		return given != null && this.password != null
				&& MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), this.password);
	}

	/** A key sent the way APIs send it: the master password, or the client key. */
	boolean isClientKey(String given) {
		return given != null && !given.isBlank() && (isMaster(given)
				|| (this.apiKey != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), this.apiKey)));
	}

	/**
	 * Who this request comes from: a session cookie, then HTTP Basic (a user, or any name with the
	 * master password), then nobody. An open Studio is the local admin.
	 */
	Principal resolve(HttpServletRequest request) {
		Principal p = fromSession(request);
		if (p == null) {
			p = fromBasic(request.getHeader("Authorization"));
		}
		if (p == null && mode().equals("open")) {
			p = Principal.local();
		}
		return p;
	}

	private Principal fromSession(HttpServletRequest request) {
		String token = cookie(request);
		if (token == null) {
			return null;
		}
		Optional<Users.Session> s = this.users.session(token);
		if (s.isEmpty()) {
			return null;
		}
		if (s.get().via().equals("password")) {
			return this.password == null ? null : Principal.master("password");
		}
		return this.users.find(s.get().name())
			.filter(Users.User::active)
			.map(u -> new Principal(u.name(), u.role(), "session", u.mustChange()))
			.orElse(null);
	}

	private Principal fromBasic(String header) {
		if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
			return null;
		}
		String decoded;
		try {
			decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
		int colon = decoded.indexOf(':');
		String name = colon < 0 ? "" : decoded.substring(0, colon);
		String given = colon < 0 ? decoded : decoded.substring(colon + 1);
		// the master password with a name that is nobody's (forja.sh sends "forja"): no hash to check
		if (isMaster(given) && (name.isBlank() || this.users.find(name).isEmpty())) {
			return Principal.master("password");
		}
		if (!name.isBlank()) {
			Optional<Users.User> u = this.users.verifyBasic(name, given);
			if (u.isPresent()) {
				return new Principal(u.get().name(), u.get().role(), "basic", u.get().mustChange());
			}
		}
		return null;
	}

	/**
	 * Signs in from the login screen. With users, the name and their password; the master password
	 * also works (with any name, or none), as admin. Opens a session and sets its cookie.
	 *
	 * @return who signed in, or empty when the name or the password is wrong
	 */
	Optional<Principal> login(HttpServletRequest request, HttpServletResponse response, String name, String given) {
		String n = name == null ? "" : name.strip();
		Principal p = null;
		if (!n.isEmpty()) {
			p = this.users.verify(n, given).map(u -> new Principal(u.name(), u.role(), "session", u.mustChange())).orElse(null);
		}
		if (p == null && isMaster(given) && (n.isEmpty() || this.users.find(n).isEmpty())) {
			p = Principal.master("password");
		}
		if (p == null) {
			return Optional.empty();
		}
		String token = this.users.open(p.name(), p.via().equals("password") ? "password" : "user");
		if (p.isUser()) {
			this.users.touch(p.name());
		}
		setCookie(request, response, token, Users.SESSION_MS / 1000);
		return Optional.of(p);
	}

	void logout(HttpServletRequest request, HttpServletResponse response) {
		this.users.close(cookie(request));
		setCookie(request, response, "", 0);
	}

	static String cookie(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		for (Cookie c : cookies) {
			if (COOKIE.equals(c.getName()) && !c.getValue().isBlank()) {
				return c.getValue();
			}
		}
		return null;
	}

	/** HttpOnly (scripts never see it), SameSite=Strict (other sites never send it), Secure on HTTPS. */
	private static void setCookie(HttpServletRequest request, HttpServletResponse response, String value, long maxAge) {
		boolean https = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
		String path = request.getContextPath() + "/forja";
		response.addHeader("Set-Cookie", COOKIE + "=" + value + "; Path=" + path + "; Max-Age=" + maxAge
				+ "; HttpOnly; SameSite=Strict" + (https ? "; Secure" : ""));
	}

	static String ip(HttpServletRequest request) {
		return request.getRemoteAddr();
	}

}
