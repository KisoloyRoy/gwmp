package com.greenwave.work;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.greenwave.work.auth.LoginAttempts;

/** Base for tests that call the HTTP API. */
@AutoConfigureMockMvc
public abstract class WebTest extends IntegrationTest {

	@Autowired
	protected MockMvc mvc;

	@Autowired
	private LoginAttempts loginAttempts;

	@BeforeEach
	void resetLoginAttempts() {
		loginAttempts.reset();
	}
}
