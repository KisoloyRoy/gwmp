package com.greenwave.work;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** Base for tests that call the HTTP API. */
@AutoConfigureMockMvc
public abstract class WebTest extends IntegrationTest {

	@Autowired
	protected MockMvc mvc;
}
