package com.greenwave.work;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.json.JsonMapper;

/**
 * Sign-in helpers for tests. They use the real CSRF flow (GET /api/csrf, then the cookie echoed
 * in X-XSRF-TOKEN) rather than MockMvc's csrf() post-processor, which replaces the CSRF filter's
 * token repository for the rest of the context and so hides the production behaviour.
 */
public final class Logins {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private Logins() {
	}

	/** Fetches the XSRF-TOKEN cookie the single-page app would hold. */
	public static Cookie csrf(MockMvc mvc) throws Exception {
		return mvc.perform(get("/api/csrf")).andExpect(status().isNoContent()).andReturn().getResponse()
				.getCookie("XSRF-TOKEN");
	}

	public static ResultActions login(MockMvc mvc, String email, String password) throws Exception {
		var xsrf = csrf(mvc);
		return mvc.perform(post("/api/session").cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
				.contentType(APPLICATION_JSON)
				.content(JSON.writeValueAsString(Map.of("email", email, "password", password))));
	}

	public static Cookie session(MockMvc mvc, String email, String password) throws Exception {
		return login(mvc, email, password).andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
	}
}
