package com.greenwave.work.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.boot.session.autoconfigure.DefaultCookieSerializerCustomizer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import com.greenwave.work.auth.internal.Problems;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Code;

import tools.jackson.databind.json.JsonMapper;

@Configuration
@EnableWebSecurity
class SecurityConfig {

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	/**
	 * Same cookie as csrf.spa() uses (XSRF-TOKEN, readable by the page). Used by GET /api/csrf to
	 * write the cookie explicitly, because the deferred token is not written on that request.
	 */
	@Bean
	CsrfTokenRepository csrfTokenRepository() {
		return CookieCsrfTokenRepository.withHttpOnlyFalse();
	}

	/** Spring Boot does not apply server.servlet.session.cookie.* to Spring Session; this does. */
	@Bean
	DefaultCookieSerializerCustomizer sessionCookie() {
		return serializer -> {
			serializer.setCookieName("SESSION");
			serializer.setCookiePath("/");
			serializer.setUseHttpOnlyCookie(true);
			serializer.setUseSecureCookie(true);
			serializer.setSameSite("Lax");
		};
	}

	@Bean
	SecurityFilterChain api(HttpSecurity http, People people, JsonMapper json, SecurityContextRepository repo,
			CsrfTokenRepository csrfTokens) throws Exception {
		http.csrf(c -> c.spa())
				.securityContext(c -> c.securityContextRepository(repo))
				.authorizeHttpRequests(a -> a
						.requestMatchers(HttpMethod.POST, "/api/session").permitAll()
						.requestMatchers(HttpMethod.DELETE, "/api/session").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/csrf").permitAll()
						.requestMatchers("/api/**").authenticated()
						.anyRequest().permitAll())
				.exceptionHandling(e -> e
						.authenticationEntryPoint((request, response, ex) ->
								Problems.write(response, json, Code.UNAUTHORISED, "Sign in required"))
						.accessDeniedHandler((request, response, ex) ->
								Problems.write(response, json, Code.FORBIDDEN, "Missing or invalid security token")))
				.addFilterBefore(new ActiveAccountFilter(people, json), AuthorizationFilter.class)
				.formLogin(f -> f.disable())
				.httpBasic(b -> b.disable())
				.logout(l -> l.disable())
				.requestCache(r -> r.disable());
		return http.build();
	}
}
