package com.greenwave.work.auth;

import static com.greenwave.work.Fixtures.PW;
import static com.greenwave.work.Logins.login;
import static com.greenwave.work.Logins.session;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.Fixtures;
import com.greenwave.work.WebTest;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.People;

@Import(Fixtures.class)
class AuthTest extends WebTest {

	@Autowired Fixtures fx;
	@Autowired People people;
	@Autowired JdbcClient jdbc;

	@Test void deactivationEndsAccessAtOnce() throws Exception {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var session = login(mvc, "CY@a.test", PW).andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
		people.deactivate(a, id);
		mvc.perform(get("/api/me").cookie(session)).andExpect(status().isUnauthorized());
	}

	@Test void failuresLookAlikeThenLock() throws Exception {
		fx.org("A");
		var wrong = login(mvc, "ann@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
		var unknown = login(mvc, "nobody@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
		assertThat(wrong).isEqualTo(unknown);
		for (int i = 0; i < 4; i++) {
			login(mvc, "ann@a.test", "wrong-password-123");
		}
		login(mvc, "ann@a.test", PW).andExpect(status().isTooManyRequests());
	}

	@Test void writingWithoutACsrfTokenIsRefused() throws Exception {
		mvc.perform(post("/api/session").contentType(APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden());
	}

	@Test void inactiveAndWrongPasswordLookAlike() throws Exception {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		people.deactivate(a, id);
		var inactive = login(mvc, "cy@a.test", PW).andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
		var wrong = login(mvc, "cy@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
		assertThat(inactive).isEqualTo(wrong);
	}

	@Test void sessionCookieIsHttpOnlySecureAndSameSiteLax() throws Exception {
		fx.org("A");
		var setCookie = login(mvc, "ann@a.test", PW).andExpect(status().isOk()).andReturn().getResponse()
				.getHeader("Set-Cookie");
		assertThat(setCookie).startsWith("SESSION=").contains("HttpOnly", "Secure", "SameSite=Lax");
	}

	@Test void idleSessionTimesOutAfterTwelveHours() throws Exception {
		var a = fx.org("A");
		login(mvc, "ann@a.test", PW).andExpect(status().isOk());
		var maxInactive = jdbc.sql("select max_inactive_interval from spring_session where principal_name = ?")
				.param(a.personId().toString()).query(Integer.class).single();
		assertThat(maxInactive).isEqualTo(43200);
	}

	@Test void meReturnsTheSignedInPerson() throws Exception {
		var a = fx.org("A");
		var session = session(mvc, "ann@a.test", PW);
		mvc.perform(get("/api/me").cookie(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.personId").value(a.personId().toString()))
				.andExpect(jsonPath("$.orgId").value(a.orgId().toString()))
				.andExpect(jsonPath("$.email").value("ann@a.test"));
	}

	@Test void anonymousApiCallIsRefusedAsProblem() throws Exception {
		mvc.perform(get("/api/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith("application/problem+json"));
	}

	@Test void signOutEndsTheSession() throws Exception {
		fx.org("A");
		var session = session(mvc, "ann@a.test", PW);
		mvc.perform(delete("/api/session").with(csrf()).cookie(session)).andExpect(status().isNoContent());
		mvc.perform(get("/api/me").cookie(session)).andExpect(status().isUnauthorized());
	}

	@Test void csrfEndpointSetsTheReadableTokenCookie() throws Exception {
		mvc.perform(get("/api/csrf"))
				.andExpect(status().isNoContent())
				.andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false));
	}

	@Test void lockLiftsFifteenMinutesAfterTheLastFailureInTheWindow() {
		var now = new AtomicReference<>(Instant.parse("2026-12-13T10:00:00Z"));
		Clock clock = new Clock() {
			@Override public ZoneId getZone() { return ZoneOffset.UTC; }
			@Override public Clock withZone(ZoneId zone) { return this; }
			@Override public Instant instant() { return now.get(); }
		};
		var attempts = new LoginAttempts(clock);
		for (int i = 0; i < 5; i++) {
			attempts.failed("ann@a.test");
		}
		assertThat(attempts.locked("ann@a.test")).isTrue();
		now.set(now.get().plus(Duration.ofMinutes(15)).plusSeconds(1));
		assertThat(attempts.locked("ann@a.test")).isFalse();
	}
}
