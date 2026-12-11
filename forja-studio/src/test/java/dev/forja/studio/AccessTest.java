package dev.forja.studio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import dev.forja.config.ForjaDatabase;

/**
 * Who gets in and what they may do, at the guard: the compatibility cases (no users, the single
 * password, the client key) and each role against the routes it may and may not use.
 */
class AccessTest {

	@TempDir
	Path dir;

	private ForjaDatabase db;

	private Users users;

	private Audit audit;

	@BeforeEach
	void setUp() {
		this.db = new ForjaDatabase(this.dir.resolve("data"));
		this.users = new Users(this.db.jdbc(), 1_000); // few iterations: the tests stay fast
		this.audit = new Audit(this.db.jdbc());
	}

	private StudioGuard guard(String password, String apiKey) {
		return new StudioGuard(new Access(password, apiKey, this.users, this.audit));
	}

	/** What the guard did with a request: let it through (and as whom), or answered it. */
	record Outcome(boolean passed, int status, Principal who, MockHttpServletResponse response) {
	}

	private Outcome call(StudioGuard guard, String method, String uri, Consumer<MockHttpServletRequest> setup) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
		if (setup != null) {
			setup.accept(request);
		}
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		guard.doFilter(request, response, chain);
		boolean passed = chain.getRequest() != null;
		return new Outcome(passed, response.getStatus(), Principal.of(request), response);
	}

	private static Consumer<MockHttpServletRequest> basic(String name, String password) {
		String token = Base64.getEncoder().encodeToString((name + ":" + password).getBytes(StandardCharsets.UTF_8));
		return r -> r.addHeader("Authorization", "Basic " + token);
	}

	private String password(String name, Role role) {
		return this.users.create(name, role, "pw-" + name + "-12345", "test").user().name().isEmpty() ? null
				: "pw-" + name + "-12345";
	}

	// ---- compatibility ----

	@Test
	void withoutUsersAndWithoutPasswordEverythingIsOpenAsBefore() throws Exception {
		StudioGuard g = guard("", "");
		Outcome o = call(g, "PUT", "/forja/api/agents/coder", null);
		assertThat(o.passed()).isTrue();
		assertThat(o.who().name()).isEqualTo("local");
		assertThat(o.who().role()).isEqualTo(Role.ADMIN);
		assertThat(call(g, "POST", "/forja/api/users", null).passed()).isTrue();
	}

	@Test
	void theSinglePasswordStillOpensEverythingAsAdmin() throws Exception {
		StudioGuard g = guard("s3cret-pass", "");
		Outcome none = call(g, "GET", "/forja/api/overview", null);
		assertThat(none.passed()).isFalse();
		assertThat(none.status()).isEqualTo(401);
		assertThat(none.response().getHeader("WWW-Authenticate")).startsWith("Basic");
		// the way forja.sh and old browsers send it: any name, the password
		Outcome ok = call(g, "PUT", "/forja/api/agents/coder", basic("forja", "s3cret-pass"));
		assertThat(ok.passed()).isTrue();
		assertThat(ok.who().role()).isEqualTo(Role.ADMIN);
		assertThat(ok.who().via()).isEqualTo("password");
		assertThat(call(g, "PUT", "/forja/api/agents/coder", basic("forja", "wrong")).status()).isEqualTo(401);
		// as a key on the client routes, as before
		assertThat(call(g, "POST", "/forja/api/agents/coder/ask", r -> r.addHeader("Authorization", "Bearer s3cret-pass")).passed()).isTrue();
	}

	@Test
	void theStudioGetsNoBrowserPasswordBox() throws Exception {
		Outcome o = call(guard("s3cret-pass", ""), "GET", "/forja/api/overview", r -> r.addHeader(StudioGuard.STUDIO_HEADER, "1"));
		assertThat(o.status()).isEqualTo(401);
		assertThat(o.response().getHeader("WWW-Authenticate")).isNull();
		assertThat(o.response().getContentAsString()).contains("\"login\":true");
	}

	@Test
	void theStudioFilesAreServedSoTheLoginScreenShows() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		assertThat(call(guard("", ""), "GET", "/forja/index.html", null).passed()).isTrue();
		assertThat(call(guard("", ""), "GET", "/forja/js/app.js", null).passed()).isTrue();
	}

	@Test
	void theClientKeyKeepsOpeningOnlyTheClientRoutes() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		StudioGuard g = guard("", "client-key-1");
		Outcome ask = call(g, "POST", "/forja/api/agents/coder/ask", r -> r.addHeader("x-api-key", "client-key-1"));
		assertThat(ask.passed()).isTrue();
		assertThat(ask.who().name()).isEqualTo("api");
		assertThat(call(g, "POST", "/forja/api/confirmations/abc", r -> r.addHeader("Authorization", "Bearer client-key-1")).passed()).isTrue();
		assertThat(call(g, "PUT", "/forja/api/agents/coder", r -> r.addHeader("x-api-key", "client-key-1")).status()).isEqualTo(401);
		assertThat(call(g, "GET", "/forja/api/overview", r -> r.addHeader("x-api-key", "client-key-1")).status()).isEqualTo(401);
	}

	@Test
	void theFirstUserTurnsTheLoginOn() throws Exception {
		StudioGuard g = guard("", "");
		assertThat(call(g, "GET", "/forja/api/overview", null).passed()).isTrue();
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "local");
		assertThat(call(g, "GET", "/forja/api/overview", null).status()).isEqualTo(401);
		assertThat(call(g, "GET", "/forja/api/overview", basic("ana", "pw-ana-12345")).passed()).isTrue();
	}

	@Test
	void withUsersTheSinglePasswordStillSignsInAsTheMasterKey() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		Access access = new Access("s3cret-pass", "", this.users, this.audit);
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/forja/api/auth/login");
		MockHttpServletResponse response = new MockHttpServletResponse();
		Principal p = access.login(request, response, "", "s3cret-pass").orElseThrow();
		assertThat(p.role()).isEqualTo(Role.ADMIN);
		String cookie = response.getHeader("Set-Cookie");
		assertThat(cookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/forja");
		String token = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
		Outcome o = call(new StudioGuard(access), "DELETE", "/forja/api/data/runs", r -> r.setCookies(new Cookie(Access.COOKIE, token)));
		assertThat(o.passed()).isTrue();
		assertThat(o.who().via()).isEqualTo("password");
	}

	// ---- roles ----

	@Test
	void aViewerSeesButDoesNotSaveAnAgent() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String pw = password("leo", Role.VIEWER);
		StudioGuard g = guard("", "");
		Outcome save = call(g, "PUT", "/forja/api/agents/coder", basic("leo", pw));
		assertThat(save.passed()).isFalse();
		assertThat(save.status()).isEqualTo(403);
		assertThat(save.response().getContentAsString()).contains("\"need\":\"editor\"").contains("\"role\":\"viewer\"");
		assertThat(call(g, "GET", "/forja/api/agents/coder", basic("leo", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/agents/preview", basic("leo", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/run", basic("leo", pw)).status()).isEqualTo(403);
		assertThat(call(g, "POST", "/forja/api/confirmations/abc", basic("leo", pw)).status()).isEqualTo(403);
	}

	@Test
	void anApproverAnswersApprovalsAndBuildsNothing() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String pw = password("bia", Role.APPROVER);
		StudioGuard g = guard("", "");
		assertThat(call(g, "POST", "/forja/api/confirmations/abc", basic("bia", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/approvals/abc", basic("bia", pw)).passed()).isTrue();
		assertThat(call(g, "GET", "/forja/api/runs", basic("bia", pw)).passed()).isTrue();
		assertThat(call(g, "PUT", "/forja/api/flows/review", basic("bia", pw)).status()).isEqualTo(403);
	}

	@Test
	void anEditorBuildsButDoesNotManagePeopleKeysOrProduction() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String pw = password("caio", Role.EDITOR);
		StudioGuard g = guard("", "");
		assertThat(call(g, "PUT", "/forja/api/agents/coder", basic("caio", pw)).passed()).isTrue();
		assertThat(call(g, "PUT", "/forja/api/triggers/daily", basic("caio", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/crivo/coder/run", basic("caio", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/confirmations/abc", basic("caio", pw)).passed()).isTrue();
		assertThat(call(g, "POST", "/forja/api/users", basic("caio", pw)).status()).isEqualTo(403);
		assertThat(call(g, "GET", "/forja/api/users", basic("caio", pw)).status()).isEqualTo(403);
		assertThat(call(g, "GET", "/forja/api/audit", basic("caio", pw)).status()).isEqualTo(403);
		assertThat(call(g, "PUT", "/forja/api/secrets/OPENAI_KEY", basic("caio", pw)).status()).isEqualTo(403);
		assertThat(call(g, "POST", "/forja/api/agents/coder/publish", basic("caio", pw)).status()).isEqualTo(403);
		assertThat(call(g, "POST", "/forja/api/users", basic("ana", "pw-ana-12345")).passed()).isTrue();
	}

	@Test
	void aTemporaryPasswordHasToBeChangedFirst() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String temp = this.users.create("dani", Role.EDITOR, null, "ana").temporaryPassword();
		assertThat(temp).hasSize(17);
		StudioGuard g = guard("", "");
		Outcome o = call(g, "GET", "/forja/api/overview", basic("dani", temp));
		assertThat(o.status()).isEqualTo(403);
		assertThat(o.response().getContentAsString()).contains("password-change");
		assertThat(call(g, "POST", "/forja/api/auth/password", basic("dani", temp)).passed()).isTrue();
		this.users.changePassword("dani", temp, "my-own-password");
		assertThat(call(g, "GET", "/forja/api/overview", basic("dani", "my-own-password")).passed()).isTrue();
	}

	@Test
	void aDeactivatedUserIsOut() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String pw = password("leo", Role.EDITOR);
		this.users.update("leo", null, false);
		assertThat(call(guard("", ""), "GET", "/forja/api/overview", basic("leo", pw)).status()).isEqualTo(401);
	}

	// ---- the audit trail ----

	@Test
	void changesAreWrittenWithWhoDidThem() throws Exception {
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "test");
		String pw = password("caio", Role.EDITOR);
		this.audit.versions(a -> 7, a -> 6);
		StudioGuard g = guard("", "hook-key");
		call(g, "PUT", "/forja/api/agents/coder", basic("caio", pw));
		call(g, "PUT", "/forja/api/secrets/OPENAI_KEY", basic("ana", "pw-ana-12345"));
		call(g, "POST", "/forja/hooks/orders", null);
		call(g, "GET", "/forja/api/agents/coder", basic("caio", pw)); // reads are not written
		call(g, "PUT", "/forja/api/agents/coder", basic("nobody", "x")); // refused: not written
		List<Audit.Event> events = this.audit.list(null, null, null, 0, 50).items();
		assertThat(events).extracting(Audit.Event::actor).containsExactly("trigger:orders", "ana", "caio");
		Audit.Event edit = events.get(2);
		assertThat(edit.action()).isEqualTo("agent.saved");
		assertThat(edit.summary()).isEqualTo("edited agent coder (v7)");
		assertThat(events.get(1).summary()).isEqualTo("changed key OPENAI_KEY");
		assertThat(this.audit.list("caio", null, null, 0, 50).total()).isEqualTo(1);
		assertThat(this.audit.list(null, "secret,provider", null, 0, 50).total()).isEqualTo(1);
		assertThat(this.audit.list(null, null, "coder", 0, 50).total()).isEqualTo(1);
		assertThat(this.audit.list(null, null, null, 1, 2).items()).hasSize(1);
	}

	// ---- people and passwords ----

	@Test
	void passwordsAreHashedWithPbkdf2AndASalt() {
		Users strong = new Users(this.db.jdbc());
		String a = strong.hash("same-password");
		String b = strong.hash("same-password");
		assertThat(a).startsWith("pbkdf2-sha256$600000$").doesNotContain("same-password");
		assertThat(a).isNotEqualTo(b);
		assertThat(Users.check("same-password", a)).isTrue();
		assertThat(Users.check("other-password", a)).isFalse();
	}

	@Test
	void theStudioIsNeverLeftWithoutAnAdmin() {
		assertThatThrownBy(() -> this.users.create("leo", Role.VIEWER, "pw-leo-12345", "local"))
			.hasMessageContaining("first user has to be an admin");
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "local");
		assertThatThrownBy(() -> this.users.update("ana", Role.EDITOR, null)).hasMessageContaining("only admin");
		assertThatThrownBy(() -> this.users.update("ana", null, false)).hasMessageContaining("only admin");
		assertThatThrownBy(() -> this.users.create("ANA", Role.EDITOR, "pw-x-1234567", "ana")).hasMessageContaining("already");
		assertThatThrownBy(() -> this.users.create("api", Role.EDITOR, "pw-x-1234567", "ana")).hasMessageContaining("reserved");
		assertThatThrownBy(() -> this.users.create("bia", Role.EDITOR, "short", "ana")).hasMessageContaining("8 characters");
	}

	@Test
	void roleNamesAlsoInPortuguese() {
		assertThat(Role.parse("leitor")).isEqualTo(Role.VIEWER);
		assertThat(Role.parse("aprovador")).isEqualTo(Role.APPROVER);
		assertThat(Role.parse("Admin")).isEqualTo(Role.ADMIN);
	}

	@Test
	void decisionsSayWhoAnsweredAndWhen() {
		Decisions decisions = new Decisions(this.db.jdbc());
		Principal bia = new Principal("bia", Role.APPROVER, "session", false);
		decisions.record("c1", "confirm", "assistant", "sendEmail", true, bia, null);
		decisions.record("c2", "step", "", "review", false, bia, "too long");
		assertThat(decisions.find(List.of("c1", "zz"))).singleElement().satisfies(d -> {
			assertThat(d.by()).isEqualTo("bia");
			assertThat(d.approved()).isTrue();
			assertThat(d.subject()).isEqualTo("sendEmail");
		});
		assertThat(decisions.latest(5)).hasSize(2);
	}

	@Test
	void theRouteTableIsCentral() {
		assertThat(AccessRules.required("GET", "/forja/api/agents/coder")).isEqualTo(Role.VIEWER);
		assertThat(AccessRules.required("PUT", "/forja/api/agents/coder")).isEqualTo(Role.EDITOR);
		assertThat(AccessRules.required("POST", "/forja/api/agents/coder/publish")).isEqualTo(Role.ADMIN);
		assertThat(AccessRules.required("POST", "/forja/api/agents/coder/versions/3/restore")).isEqualTo(Role.EDITOR);
		assertThat(AccessRules.required("POST", "/forja/api/confirmations/x")).isEqualTo(Role.APPROVER);
		assertThat(AccessRules.required("GET", "/forja/api/users")).isEqualTo(Role.ADMIN);
		assertThat(AccessRules.required("GET", "/forja/api/secrets")).isEqualTo(Role.VIEWER);
		assertThat(AccessRules.required("DELETE", "/forja/api/secrets/X")).isEqualTo(Role.ADMIN);
		assertThat(AccessRules.required("POST", "/forja/api/bundle")).isEqualTo(Role.ADMIN);
		assertThat(AccessRules.required("PATCH", "/forja/api/anything/new")).isEqualTo(Role.EDITOR);
	}

}
