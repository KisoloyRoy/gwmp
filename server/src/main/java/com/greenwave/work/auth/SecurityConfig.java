package com.greenwave.work.auth;

import jakarta.servlet.DispatcherType;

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
	 * The same cookie store csrf.spa() reads (XSRF-TOKEN). GET /api/csrf uses it to obtain the raw
	 * token; its own Set-Cookie carries the same Secure and SameSite=Lax as the controller's.
	 */
	@Bean
	CsrfTokenRepository csrfTokenRepository(CookieSettings cookies) {
		var repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		repository.setCookieCustomizer(c -> c.secure(cookies.secure()).sameSite("Lax"));
		return repository;
	}

	/** Spring Boot does not apply server.servlet.session.cookie.* to Spring Session; this does. */
	@Bean
	DefaultCookieSerializerCustomizer sessionCookie(CookieSettings cookies) {
		return serializer -> {
			serializer.setCookieName("SESSION");
			serializer.setCookiePath("/");
			serializer.setUseHttpOnlyCookie(true);
			serializer.setUseSecureCookie(cookies.secure());
			serializer.setSameSite("Lax");
		};
	}

	@Bean
	SecurityFilterChain api(HttpSecurity http, People people, JsonMapper json, SecurityContextRepository repo,
			CsrfTokenRepository csrfTokens) throws Exception {
		http.csrf(c -> c.spa().csrfTokenRepository(csrfTokens))
				.securityContext(c -> c.securityContextRepository(repo))
				.authorizeHttpRequests(a -> a
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers(HttpMethod.POST, "/api/session").permitAll()
						.requestMatchers(HttpMethod.DELETE, "/api/session").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/csrf").permitAll()
						.requestMatchers("/api/**").authenticated()
						.requestMatchers("/", "/index.html", "/assets/**", "/favicon.ico").permitAll()
						.anyRequest().denyAll())
				.exceptionHandling(e -> e
						.authenticationEntryPoint((request, response, ex) ->
								Problems.write(request, response, json, Code.UNAUTHORISED, "Sign in required"))
						.accessDeniedHandler((request, response, ex) ->
								Problems.write(request, response, json, Code.FORBIDDEN, "Missing or invalid security token")))
				.addFilterBefore(new ActiveAccountFilter(people), AuthorizationFilter.class)
				.formLogin(f -> f.disable())
				.httpBasic(b -> b.disable())
				.logout(l -> l.disable())
				.requestCache(r -> r.disable());
		return http.build();
	}
}
