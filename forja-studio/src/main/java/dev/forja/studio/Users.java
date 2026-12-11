package dev.forja.studio;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The people who sign in to the Studio, each with a {@link Role}, and their sessions.
 *
 * <p>Passwords are kept as PBKDF2-HMAC-SHA256 with a random salt per person and many iterations,
 * never in the clear. A session is a random token in an HttpOnly cookie; only its SHA-256 is
 * stored, so the database alone does not let anyone in.
 *
 * <p>No user at all is how the Studio has always been: open, or behind the single
 * {@code forja.password}. The first user turns the login screen on.
 */
public class Users {

	/** OWASP's 2023 advice for PBKDF2-HMAC-SHA256. */
	static final int ITERATIONS = 600_000;

	static final long SESSION_MS = 7L * 24 * 3600 * 1000;

	private static final long LOCK_WINDOW_MS = 15 * 60 * 1000L;

	private static final int LOCK_AFTER = 5;

	private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}._@-]{2,60}");

	private static final List<String> RESERVED = List.of("api", "local");

	private static final SecureRandom RANDOM = new SecureRandom();

	private final JdbcClient jdbc;

	private final int iterations;

	/** Sessions by the SHA-256 of their token, kept in memory too: every request reads one. */
	private final Map<String, Session> sessions = new ConcurrentHashMap<>();

	/** Recent Basic logins, so a script does not pay the password hash on every call. */
	private final Map<String, Long> basicOk = new ConcurrentHashMap<>();

	/** Failed logins by "address|name": the first of the window and how many. */
	private final Map<String, long[]> failures = new ConcurrentHashMap<>();

	private volatile Map<String, User> byName = Map.of();

	/** A hash of nothing in particular, checked against when the name does not exist. */
	private final String decoy;

	public Users(JdbcClient jdbc) {
		this(jdbc, ITERATIONS);
	}

	Users(JdbcClient jdbc, int iterations) {
		this.jdbc = jdbc;
		this.iterations = iterations;
		this.decoy = hash(temporaryPassword());
		jdbc.sql("""
				CREATE TABLE IF NOT EXISTS forja_users (
				  name TEXT PRIMARY KEY COLLATE NOCASE,
				  role TEXT NOT NULL,
				  password TEXT NOT NULL,
				  active INTEGER NOT NULL DEFAULT 1,
				  must_change INTEGER NOT NULL DEFAULT 0,
				  created_at INTEGER NOT NULL,
				  created_by TEXT,
				  last_login INTEGER)""").update();
		jdbc.sql("""
				CREATE TABLE IF NOT EXISTS forja_user_sessions (
				  token_hash TEXT PRIMARY KEY,
				  name TEXT NOT NULL,
				  via TEXT NOT NULL,
				  created_at INTEGER NOT NULL,
				  expires_at INTEGER NOT NULL)""").update();
		jdbc.sql("DELETE FROM forja_user_sessions WHERE expires_at < ?").param(System.currentTimeMillis()).update();
		jdbc.sql("SELECT token_hash, name, via, created_at, expires_at FROM forja_user_sessions")
			.query((rs, i) -> new Session(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)))
			.list()
			.forEach(s -> this.sessions.put(s.tokenHash(), s));
		reload();
	}

	public record User(String name, Role role, boolean active, boolean mustChange, long createdAt, String createdBy,
			Long lastLogin) {
	}

	record Session(String tokenHash, String name, String via, long createdAt, long expiresAt) {
	}

	/** A new account, with the temporary password when none was chosen (shown once). */
	public record Created(User user, String temporaryPassword) {
	}

	// ---- people ----

	/** Whether anyone has an account: from then on the Studio asks who you are. */
	public boolean any() {
		return !this.byName.isEmpty();
	}

	public List<User> list() {
		return this.byName.values().stream().sorted((a, b) -> a.name().compareToIgnoreCase(b.name())).toList();
	}

	public Optional<User> find(String name) {
		return name == null ? Optional.empty() : Optional.ofNullable(this.byName.get(name.toLowerCase()));
	}

	/**
	 * Creates an account. With no {@code password}, makes a temporary one that has to be changed at
	 * the first sign-in. The very first account is always an admin, so nobody is left without one.
	 */
	public synchronized Created create(String name, Role role, String password, String by) {
		String n = name == null ? "" : name.strip();
		if (!NAME.matcher(n).matches()) {
			throw new IllegalArgumentException("A user name has 2 to 60 letters, digits, dots, dashes, _ or @");
		}
		if (RESERVED.contains(n.toLowerCase())) {
			throw new IllegalArgumentException("'" + n + "' is reserved: pick another name");
		}
		if (find(n).isPresent()) {
			throw new IllegalArgumentException("There is already a user " + n);
		}
		if (!any() && role != Role.ADMIN) {
			throw new IllegalArgumentException("The first user has to be an admin: someone must be able to manage the others");
		}
		boolean temporary = password == null || password.isEmpty();
		String pw = temporary ? temporaryPassword() : checkStrength(password);
		this.jdbc.sql("INSERT INTO forja_users(name, role, password, active, must_change, created_at, created_by) VALUES (?, ?, ?, 1, ?, ?, ?)")
			.params(n, role.id(), hash(pw), temporary ? 1 : 0, System.currentTimeMillis(), by)
			.update();
		reload();
		return new Created(find(n).orElseThrow(), temporary ? pw : null);
	}

	/** Changes someone's role or turns their account on or off; never leaves the Studio without an admin. */
	public synchronized User update(String name, Role role, Boolean active) {
		User u = find(name).orElseThrow(() -> new IllegalArgumentException("No user " + name));
		Role newRole = role == null ? u.role() : role;
		boolean newActive = active == null ? u.active() : active;
		boolean wasAdmin = u.active() && u.role() == Role.ADMIN;
		if (wasAdmin && (newRole != Role.ADMIN || !newActive) && activeAdmins() <= 1) {
			throw new IllegalArgumentException(u.name() + " is the only admin: make someone else admin first");
		}
		this.jdbc.sql("UPDATE forja_users SET role = ?, active = ? WHERE name = ?")
			.params(newRole.id(), newActive ? 1 : 0, u.name())
			.update();
		if (!newActive) {
			closeAll(u.name());
		}
		reload();
		return find(name).orElseThrow();
	}

	/** A new temporary password (to be changed at the next sign-in); their sessions end. */
	public synchronized String reset(String name) {
		User u = find(name).orElseThrow(() -> new IllegalArgumentException("No user " + name));
		String pw = temporaryPassword();
		this.jdbc.sql("UPDATE forja_users SET password = ?, must_change = 1 WHERE name = ?").params(hash(pw), u.name()).update();
		closeAll(u.name());
		reload();
		return pw;
	}

	/** Someone changing their own password: the current one is asked again. */
	public synchronized void changePassword(String name, String current, String next) {
		User u = find(name).orElseThrow(() -> new IllegalArgumentException("No user " + name));
		if (!matches(u.name(), current)) {
			throw new IllegalArgumentException("The current password is not right");
		}
		if (next != null && next.equals(current)) {
			throw new IllegalArgumentException("Pick a password different from the current one");
		}
		this.jdbc.sql("UPDATE forja_users SET password = ?, must_change = 0 WHERE name = ?")
			.params(hash(checkStrength(next)), u.name())
			.update();
		reload();
	}

	/** The active account with this name and password, if they match. */
	public Optional<User> verify(String name, String password) {
		Optional<User> u = find(name).filter(User::active);
		if (u.isEmpty()) {
			// as slow as a real check, so the time does not tell which names exist
			check(password == null ? "" : password, this.decoy);
			return Optional.empty();
		}
		if (password == null || !matches(u.get().name(), password)) {
			return Optional.empty();
		}
		return u;
	}

	/** {@link #verify}, remembered for a few minutes, for HTTP Basic on every call. */
	Optional<User> verifyBasic(String name, String password) {
		String key = sha256(name.toLowerCase() + "\u0000" + password);
		Long until = this.basicOk.get(key);
		if (until != null && until > System.currentTimeMillis()) {
			return find(name).filter(User::active);
		}
		Optional<User> u = verify(name, password);
		u.ifPresent(x -> this.basicOk.put(key, System.currentTimeMillis() + 5 * 60_000));
		return u;
	}

	void touch(String name) {
		this.jdbc.sql("UPDATE forja_users SET last_login = ? WHERE name = ?").params(System.currentTimeMillis(), name).update();
		reload();
	}

	private long activeAdmins() {
		return this.byName.values().stream().filter(u -> u.active() && u.role() == Role.ADMIN).count();
	}

	private boolean matches(String name, String password) {
		String stored = this.jdbc.sql("SELECT password FROM forja_users WHERE name = ?").param(name).query(String.class).optional().orElse(null);
		return stored != null && password != null && check(password, stored);
	}

	private void reload() {
		Map<String, User> m = new ConcurrentHashMap<>();
		this.jdbc.sql("SELECT name, role, active, must_change, created_at, created_by, last_login FROM forja_users")
			.query((rs, i) -> new User(rs.getString(1), Role.parse(rs.getString(2)), rs.getInt(3) == 1, rs.getInt(4) == 1,
					rs.getLong(5), rs.getString(6), rs.getObject(7) == null ? null : Long.valueOf(rs.getLong(7))))
			.list()
			.forEach(u -> m.put(u.name().toLowerCase(), u));
		this.byName = m;
		this.basicOk.clear();
	}

	// ---- sessions ----

	/** Opens a session and gives back its token, for the cookie. */
	String open(String name, String via) {
		byte[] raw = new byte[32];
		RANDOM.nextBytes(raw);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		long now = System.currentTimeMillis();
		Session s = new Session(sha256(token), name, via, now, now + SESSION_MS);
		this.jdbc.sql("INSERT INTO forja_user_sessions(token_hash, name, via, created_at, expires_at) VALUES (?, ?, ?, ?, ?)")
			.params(s.tokenHash(), s.name(), s.via(), s.createdAt(), s.expiresAt())
			.update();
		this.sessions.put(s.tokenHash(), s);
		return token;
	}

	Optional<Session> session(String token) {
		if (token == null || token.isBlank()) {
			return Optional.empty();
		}
		Session s = this.sessions.get(sha256(token));
		if (s == null) {
			return Optional.empty();
		}
		if (s.expiresAt() < System.currentTimeMillis()) {
			close(token);
			return Optional.empty();
		}
		return Optional.of(s);
	}

	void close(String token) {
		if (token == null) {
			return;
		}
		String h = sha256(token);
		this.sessions.remove(h);
		this.jdbc.sql("DELETE FROM forja_user_sessions WHERE token_hash = ?").param(h).update();
	}

	void closeAll(String name) {
		this.sessions.values().removeIf(s -> s.name().equalsIgnoreCase(name) && !s.via().equals("password"));
		this.jdbc.sql("DELETE FROM forja_user_sessions WHERE name = ? COLLATE NOCASE AND via <> 'password'").param(name).update();
	}

	// ---- too many wrong passwords ----

	/** Whether this address has tried this name too many times lately. */
	boolean locked(String key) {
		long[] f = this.failures.get(key);
		return f != null && f[1] >= LOCK_AFTER && System.currentTimeMillis() - f[0] < LOCK_WINDOW_MS;
	}

	void failed(String key) {
		long now = System.currentTimeMillis();
		this.failures.compute(key, (k, f) -> f == null || now - f[0] >= LOCK_WINDOW_MS ? new long[] { now, 1 } : new long[] { f[0], f[1] + 1 });
		if (this.failures.size() > 10_000) {
			this.failures.entrySet().removeIf(e -> now - e.getValue()[0] >= LOCK_WINDOW_MS);
		}
	}

	void succeeded(String key) {
		this.failures.remove(key);
	}

	// ---- passwords ----

	static String checkStrength(String password) {
		if (password == null || password.length() < 8) {
			throw new IllegalArgumentException("A password needs at least 8 characters");
		}
		if (password.length() > 200) {
			throw new IllegalArgumentException("A password has at most 200 characters");
		}
		return password;
	}

	/** Easy to read out and type: no 0/O or 1/l, in groups. */
	static String temporaryPassword() {
		String chars = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 15; i++) {
			if (i > 0 && i % 5 == 0) {
				sb.append('-');
			}
			sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
		}
		return sb.toString();
	}

	/** {@code pbkdf2-sha256$iterations$salt$hash}, salt and hash in Base64. */
	String hash(String password) {
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		byte[] dk = pbkdf2(password, salt, this.iterations);
		Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
		return "pbkdf2-sha256$" + this.iterations + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(dk);
	}

	static boolean check(String password, String stored) {
		String[] parts = stored.split("\\$");
		if (parts.length != 4 || !parts[0].equals("pbkdf2-sha256")) {
			return false;
		}
		byte[] salt = Base64.getDecoder().decode(parts[2]);
		byte[] expected = Base64.getDecoder().decode(parts[3]);
		return MessageDigest.isEqual(pbkdf2(password, salt, Integer.parseInt(parts[1])), expected);
	}

	private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
		PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
		try {
			return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
		finally {
			spec.clearPassword();
		}
	}

	static String sha256(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static List<String> roles() {
		List<String> out = new ArrayList<>();
		for (Role r : Role.values()) {
			out.add(r.id());
		}
		return out;
	}

}
