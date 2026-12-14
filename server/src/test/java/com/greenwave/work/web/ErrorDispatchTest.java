package com.greenwave.work.web;

import static com.greenwave.work.Fixtures.PW;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;

/** Real servlet container: error dispatches must not fall into denyAll. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "app.cookie.secure=false")
@Import({ Fixtures.class, ErrorDispatchTest.Boom.class })
@EnabledIf("canOpenSelector")
class ErrorDispatchTest extends IntegrationTest {

	/**
	 * Tomcat and the JDK HTTP stack need a NIO selector, which on some Windows hosts cannot be
	 * opened (AF_UNIX loopback blocked). Where that is so the real-servlet checks are skipped; the
	 * MockMvc twin in ErrorsTest still covers the handlers.
	 */
	static boolean canOpenSelector() {
		try (var ignored = java.nio.channels.Selector.open()) {
			return true;
		}
		catch (java.io.IOException | RuntimeException e) {
			return false;
		}
	}

	@RestController
	public static class BoomController {
		@GetMapping("/api/test-boom")
		String boom() {
			throw new IllegalStateException("secret internals");
		}
	}

	@TestConfiguration
	public static class Boom {
		@Bean
		BoomController boomController() {
			return new BoomController();
		}
	}

	@Autowired Fixtures fx;
	@LocalServerPort int port;

	private final Map<String, String> cookies = new LinkedHashMap<>();
	private final java.util.List<String> xsrfSetCookies = new java.util.ArrayList<>();

	private record Reply(int statusCode, String contentType, String body) {
	}

	private Reply send(String method, String path, String body) throws Exception {
		var c = (HttpURLConnection) URI.create("http://localhost:" + port + path).toURL().openConnection();
		c.setInstanceFollowRedirects(false);
		c.setRequestMethod(method);
		if (!cookies.isEmpty()) {
			var header = new StringBuilder();
			cookies.forEach((k, v) -> header.append(header.isEmpty() ? "" : "; ").append(k).append('=').append(v));
			c.setRequestProperty("Cookie", header.toString());
			if (cookies.containsKey("XSRF-TOKEN")) {
				c.setRequestProperty("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
			}
		}
		if (body != null) {
			c.setDoOutput(true);
			c.setRequestProperty("Content-Type", "application/json");
			c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
		}
		int status = c.getResponseCode();
		var in = status >= 400 ? c.getErrorStream() : c.getInputStream();
		var text = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
		var setCookies = c.getHeaderFields().get("Set-Cookie");
		if (setCookies != null) {
			setCookies.forEach(h -> {
				if (h.startsWith("XSRF-TOKEN=")) {
					xsrfSetCookies.add(h);
				}
				var pair = h.substring(0, h.indexOf(';') < 0 ? h.length() : h.indexOf(';'));
				cookies.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
			});
		}
		return new Reply(status, c.getContentType() == null ? "" : c.getContentType(), text);
	}

	private void signIn() throws Exception {
		fx.org("A");
		assertThat(send("GET", "/api/csrf", null).statusCode()).isEqualTo(204);
		var r = send("POST", "/api/session", "{\"email\":\"ann@a.test\",\"password\":\"" + PW + "\"}");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(xsrfSetCookies).isNotEmpty()
				.allSatisfy(h -> assertThat(h).contains("SameSite=Lax").doesNotContain("Secure"));
	}

	@Test void unknownRouteIsA404ProblemWhenSignedInAndA401WhenNot() throws Exception {
		assertThat(send("GET", "/api/nope", null).statusCode()).isEqualTo(401);
		cookies.clear();
		signIn();
		var r = send("GET", "/api/nope", null);
		assertThat(r.statusCode()).isEqualTo(404);
		assertThat(r.contentType()).startsWith("application/problem+json");
		assertThat(r.body()).contains("NOT_FOUND");
	}

	@Test void unexpectedFailureIsA500ProblemWithoutInternals() throws Exception {
		signIn();
		var r = send("GET", "/api/test-boom", null);
		assertThat(r.statusCode()).isEqualTo(500);
		assertThat(r.contentType()).startsWith("application/problem+json");
		assertThat(r.body()).contains("Something went wrong").doesNotContain("secret internals");
	}
}
