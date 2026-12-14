package com.greenwave.work.auth;

import static com.greenwave.work.Fixtures.PW;
import static com.greenwave.work.Logins.login;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import com.greenwave.work.Fixtures;
import com.greenwave.work.WebTest;

@Import(Fixtures.class)
@TestPropertySource(properties = "app.cookie.secure=false")
class CookieSecureOffTest extends WebTest {

	@Autowired Fixtures fx;

	@Test void sessionAndXsrfCookiesAreNotSecureButKeepTheirOtherFlags() throws Exception {
		fx.org("A");
		var xsrf = mvc.perform(get("/api/csrf")).andExpect(status().isNoContent()).andReturn().getResponse()
				.getHeaders("Set-Cookie").stream().filter(h -> h.startsWith("XSRF-TOKEN=")).reduce((a, b) -> b)
				.orElseThrow();
		assertThat(xsrf).doesNotContain("Secure").contains("SameSite=Lax");
		var all = new java.util.ArrayList<String>(mvc.perform(get("/api/csrf")).andReturn().getResponse().getHeaders("Set-Cookie"));
		all.addAll(login(mvc, "ann@a.test", PW).andReturn().getResponse().getHeaders("Set-Cookie"));
		assertThat(all.stream().filter(h -> h.startsWith("XSRF-TOKEN=")).toList()).isNotEmpty()
				.allSatisfy(h -> assertThat(h).doesNotContain("Secure"));

		var session = login(mvc, "ann@a.test", PW).andExpect(status().isOk()).andReturn().getResponse()
				.getHeader("Set-Cookie");
		assertThat(session).startsWith("SESSION=").doesNotContain("Secure").contains("HttpOnly", "SameSite=Lax");
	}
}
