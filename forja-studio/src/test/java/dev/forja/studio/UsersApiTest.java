package dev.forja.studio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import dev.forja.config.ForjaDatabase;

/** Signing in and managing people over HTTP, through the guard, as the Studio does. */
class UsersApiTest {

	@TempDir
	Path dir;

	private Users users;

	private Audit audit;

	private MockMvc mvc(String password) {
		Access access = new Access(password, "", this.users, this.audit);
		ForjaDatabase db = new ForjaDatabase(this.dir.resolve("data"));
		return MockMvcBuilders.standaloneSetup(new UsersApi(access, new Decisions(db.jdbc()), new MockEnvironment()))
			.addFilters(new StudioGuard(access))
			.build();
	}

	@BeforeEach
	void setUp() {
		ForjaDatabase db = new ForjaDatabase(this.dir.resolve("data"));
		this.users = new Users(db.jdbc(), 1_000);
		this.audit = new Audit(db.jdbc());
	}

	private static Cookie session(MvcResult r) {
		String header = r.getResponse().getHeader("Set-Cookie");
		assertThat(header).isNotNull();
		return new Cookie(Access.COOKIE, header.substring(header.indexOf('=') + 1, header.indexOf(';')));
	}

	@Test
	void theOldPasswordStillSignsIn() throws Exception {
		MockMvc mvc = mvc("s3cret-pass");
		mvc.perform(get("/forja/api/auth/me")).andExpect(status().isOk())
			.andExpect(jsonPath("$.mode").value("password"))
			.andExpect(jsonPath("$.user").isEmpty());
		mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"nope\"}"))
			.andExpect(status().isUnauthorized());
		MvcResult ok = mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\":\"s3cret-pass\"}")).andExpect(status().isOk()).andReturn();
		mvc.perform(get("/forja/api/auth/me").cookie(session(ok)))
			.andExpect(jsonPath("$.user.role").value("admin"))
			.andExpect(jsonPath("$.user.via").value("password"));
		assertThat(this.audit.list(null, "login", null, 0, 10).items()).extracting(Audit.Event::action)
			.containsExactly("login", "login.failed");
	}

	@Test
	void theFirstAdminCreatesPeopleWhoSignInWithTheirTemporaryPassword() throws Exception {
		MockMvc mvc = mvc("");
		// open: the local admin creates the first user
		mvc.perform(post("/forja/api/users").contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"ana\",\"role\":\"admin\",\"password\":\"pw-ana-12345\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.mode").value("users"))
			.andExpect(jsonPath("$.password").doesNotExist());
		// from now on the Studio asks who you are
		mvc.perform(get("/forja/api/users")).andExpect(status().isUnauthorized());
		Cookie ana = session(mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"ana\",\"password\":\"pw-ana-12345\"}")).andExpect(status().isOk()).andReturn());
		MvcResult created = mvc.perform(post("/forja/api/users").cookie(ana).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"bia\",\"role\":\"aprovador\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.user.role").value("approver"))
			.andReturn();
		String temp = created.getResponse().getContentAsString().replaceAll(".*\"password\":\"([^\"]+)\".*", "$1");
		Cookie bia = session(mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"bia\",\"password\":\"" + temp + "\"}"))
			.andExpect(jsonPath("$.user.mustChange").value(true)).andReturn());
		mvc.perform(get("/forja/api/decisions").cookie(bia)).andExpect(status().isForbidden());
		mvc.perform(post("/forja/api/auth/password").cookie(bia).contentType(MediaType.APPLICATION_JSON)
			.content("{\"current\":\"" + temp + "\",\"next\":\"bia-own-password\"}")).andExpect(status().isOk());
		mvc.perform(get("/forja/api/decisions").cookie(bia)).andExpect(status().isOk());
		// an approver does not manage people
		mvc.perform(put("/forja/api/users/ana").cookie(bia).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"viewer\"}"))
			.andExpect(status().isForbidden());
		// the admin cannot demote the only admin
		mvc.perform(put("/forja/api/users/ana").cookie(ana).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"viewer\"}"))
			.andExpect(status().isBadRequest());
		mvc.perform(get("/forja/api/audit").cookie(ana)).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].action").value("password.changed"))
			.andExpect(jsonPath("$.total").value(5));
		// signing out ends the session
		mvc.perform(post("/forja/api/auth/logout").cookie(ana)).andExpect(status().isOk());
		mvc.perform(get("/forja/api/users").cookie(ana)).andExpect(status().isUnauthorized());
	}

	@Test
	void tooManyWrongPasswordsWait() throws Exception {
		MockMvc mvc = mvc("");
		this.users.create("ana", Role.ADMIN, "pw-ana-12345", "local");
		for (int i = 0; i < 5; i++) {
			mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"ana\",\"password\":\"x\"}"))
				.andExpect(status().isUnauthorized());
		}
		mvc.perform(post("/forja/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"ana\",\"password\":\"pw-ana-12345\"}"))
			.andExpect(status().isTooManyRequests());
	}

}
