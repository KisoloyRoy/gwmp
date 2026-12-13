package com.greenwave.work;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.json.JsonMapper;

/** Sign-in helpers for tests. */
public final class Logins {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private Logins() {
	}

	public static ResultActions login(MockMvc mvc, String email, String password) throws Exception {
		return mvc.perform(post("/api/session").with(csrf()).contentType(APPLICATION_JSON)
				.content(JSON.writeValueAsString(Map.of("email", email, "password", password))));
	}

	public static Cookie session(MockMvc mvc, String email, String password) throws Exception {
		return login(mvc, email, password).andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
	}
}
