package com.greenwave.work.auth;

import static com.greenwave.work.Fixtures.PW;
import static com.greenwave.work.Logins.login;
import static com.greenwave.work.Logins.session;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.Fixtures;
import com.greenwave.work.Logins;
import com.greenwave.work.WebTest;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.People;

@Import(Fixtures.class)
class AuthTest extends WebTest {

	@Autowired Fixtures fx;
	@Autowired People people;
	@Autowired JdbcClient jdbc;
	@Autowired LoginAttempts attempts;

	@BeforeEach void resetAttempts() {
		attempts.reset();
	}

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

	@Test void parallelWrongPasswordsAreCappedAtFive() throws Exception {
		fx.org("A");
		var start = new CountDownLatch(1);
		var pool = Executors.newFixedThreadPool(20);
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < 20; i++) {
				results.add(pool.submit(() -> {
					start.await();
					return login(mvc, "ann@a.test", "wrong-password-123").andReturn().getResponse().getStatus();
				}));
			}
			start.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (var result : results) {
				statuses.add(result.get(60, TimeUnit.SECONDS));
			}
			assertThat(statuses).filteredOn(s -> s == 401).hasSize(5);
			assertThat(statuses).filteredOn(s -> s == 429).hasSize(15);
		}
		finally {
			pool.shutdownNow();
		}
		login(mvc, "ann@a.test", PW).andExpect(status().isTooManyRequests());
	}

	@Test void overLongEmailIsRefusedBeforeTheThrottle() throws Exception {
		fx.org("A");
		var before = attempts.size();
		login(mvc, "a".repeat(250) + "@a.test", "wrong-password-123").andExpect(status().isBadRequest());
		assertThat(attempts.size()).isEqualTo(before);
	}

	@Test void writingWithoutACsrfTokenIsRefused() throws Exception {
		mvc.perform(post("/api/session").contentType(APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden());
	}

	@Test void csrfCookieFromTheServerIsTheOneTheChainChecks() throws Exception {
		fx.org("A");
		var xsrf = mvc.perform(get("/api/csrf")).andExpect(status().isNoContent()).andReturn().getResponse()
				.getCookie("XSRF-TOKEN");
		var body = "{\"email\":\"ann@a.test\",\"password\":\"" + PW + "\"}";
		mvc.perform(post("/api/session").cookie(xsrf).header("X-XSRF-TOKEN", "not-the-token")
				.contentType(APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
		mvc.perform(post("/api/session").cookie(xsrf)
				.contentType(APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
		mvc.perform(post("/api/session").cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
				.contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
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
		var xsrf = Logins.csrf(mvc);
		mvc.perform(delete("/api/session").cookie(session, xsrf).header("X-XSRF-TOKEN", xsrf.getValue()))
				.andExpect(status().isNoContent());
		mvc.perform(get("/api/me").cookie(session)).andExpect(status().isUnauthorized());
	}

	@Test void csrfEndpointSetsTheReadableTokenCookie() throws Exception {
		var response = mvc.perform(get("/api/csrf"))
				.andExpect(status().isNoContent())
				.andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false))
				.andReturn().getResponse();
		var xsrf = response.getHeaders("Set-Cookie").stream().filter(h -> h.startsWith("XSRF-TOKEN=")).toList();
		assertThat(xsrf).isNotEmpty();
		assertThat(xsrf.stream().map(h -> h.substring(0, h.indexOf(';'))).distinct()).hasSize(1);
		assertThat(xsrf.get(xsrf.size() - 1)).contains("Secure", "SameSite=Lax");
	}

	@Test void staleCookieOfDeactivatedPersonStillBootstrapsCsrfAndSignIn() throws Exception {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var stale = session(mvc, "cy@a.test", PW);
		people.deactivate(a, id);
		mvc.perform(get("/api/csrf").cookie(stale)).andExpect(status().isNoContent());
		mvc.perform(get("/api/me").cookie(stale)).andExpect(status().isUnauthorized());
		session(mvc, "ann@a.test", PW);
	}

	@Test void unknownPagesAndApiRoutesWithoutASessionAreRefused() throws Exception {
		fx.org("A");
		mvc.perform(get("/secret-report")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/people")).andExpect(status().isUnauthorized());
	}

	@Test void lockLiftsFifteenMinutesAfterTheLastAttemptInTheWindow() {
		var now = new AtomicReference<>(Instant.parse("2026-12-13T10:00:00Z"));
		Clock clock = new Clock() {
			@Override public ZoneId getZone() { return ZoneOffset.UTC; }
			@Override public Clock withZone(ZoneId zone) { return this; }
			@Override public Instant instant() { return now.get(); }
		};
		var throttle = new LoginAttempts(clock);
		for (int i = 0; i < 5; i++) {
			assertThat(throttle.tryAcquire("ann@a.test")).isTrue();
		}
		assertThat(throttle.tryAcquire("ann@a.test")).isFalse();
		now.set(now.get().plus(Duration.ofMinutes(15)).plusSeconds(1));
		assertThat(throttle.tryAcquire("ann@a.test")).isTrue();
	}

	@Test void sprayingDistinctEmailsNeverGrowsTheThrottlePastItsCap() {
		Clock fixed = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC);
		var throttle = new LoginAttempts(fixed);
		for (int i = 0; i < LoginAttempts.MAX_KEYS + 5_000; i++) {
			throttle.tryAcquire("unknown" + i + "@x.test");
		}
		assertThat(throttle.size()).isEqualTo(LoginAttempts.MAX_KEYS);
	}

	@Test void lockoutHoldsForControlCharAndPaddedVariantsOfTheSameEmail() throws Exception {
		fx.org("A");
		for (int i = 0; i < 5; i++) {
			login(mvc, "ann@a.test", "wrong-password-123");
		}
		login(mvc, "\u0001ann@a.test", PW).andExpect(status().isTooManyRequests());
		login(mvc, "  ANN@A.test ", PW).andExpect(status().isTooManyRequests());
	}

	@Test void controlCharEmailGetsTheGeneric401ChargedToTheNormalisedKey() throws Exception {
		fx.org("A");
		var wrong = login(mvc, "ann@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
		var control = login(mvc, "\u0001ann@a.test", PW).andExpect(status().isUnauthorized()).andReturn()
				.getResponse().getContentAsString();
		assertThat(control).isEqualTo(wrong);
		for (int i = 0; i < 3; i++) {
			login(mvc, "\u0001ann@a.test", PW);
		}
		login(mvc, "ann@a.test", PW).andExpect(status().isTooManyRequests());
	}

	@Test void mixedCaseSpacePaddedEmailSignsInOverHttp() throws Exception {
		fx.org("A");
		login(mvc, "  AnN@A.TEST ", PW).andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value("ann@a.test"));
	}

	@Test void overLongPasswordIsRefusedBeforeHashing() throws Exception {
		fx.org("A");
		var before = attempts.size();
		login(mvc, "ann@a.test", "p".repeat(SessionController.MAX_PASSWORD + 1)).andExpect(status().isBadRequest());
		assertThat(attempts.size()).isEqualTo(before);
		login(mvc, "ann@a.test", "p".repeat(SessionController.MAX_PASSWORD)).andExpect(status().isUnauthorized());
	}

	@Test void everyXsrfSetCookieOnCsrfAndSignInCarriesSecure() throws Exception {
		fx.org("A");
		var headers = new ArrayList<String>(mvc.perform(get("/api/csrf")).andReturn().getResponse()
				.getHeaders("Set-Cookie"));
		headers.addAll(login(mvc, "ann@a.test", PW).andReturn().getResponse().getHeaders("Set-Cookie"));
		var xsrf = headers.stream().filter(h -> h.startsWith("XSRF-TOKEN=")).toList();
		assertThat(xsrf).isNotEmpty().allSatisfy(h -> assertThat(h).contains("Secure"));
	}
}
