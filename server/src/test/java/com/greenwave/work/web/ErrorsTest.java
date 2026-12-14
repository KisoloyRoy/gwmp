package com.greenwave.work.web;

import static com.greenwave.work.Logins.session;
import static com.greenwave.work.Fixtures.PW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import com.greenwave.work.Fixtures;
import com.greenwave.work.WebTest;

@Import({ Fixtures.class, ErrorDispatchTest.Boom.class })
class ErrorsTest extends WebTest {

	@Autowired Fixtures fx;

	@Test void unknownRouteIsA404ProblemForASignedInCallerAnd401ForAnonymous() throws Exception {
		fx.org("A");
		var session = session(mvc, "ann@a.test", PW);
		mvc.perform(get("/api/nope").cookie(session)).andExpect(status().isNotFound())
				.andExpect(content().contentTypeCompatibleWith("application/problem+json"));
		mvc.perform(get("/api/nope")).andExpect(status().isUnauthorized());
	}

	@Test void unexpectedFailureIsA500ProblemThatHidesTheCause() throws Exception {
		fx.org("A");
		var session = session(mvc, "ann@a.test", PW);
		var body = mvc.perform(get("/api/test-boom").cookie(session)).andExpect(status().isInternalServerError())
				.andExpect(content().contentTypeCompatibleWith("application/problem+json"))
				.andReturn().getResponse().getContentAsString();
		assertThat(body).contains("Something went wrong").doesNotContain("secret internals");
	}
}
