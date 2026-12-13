package com.greenwave.work.auth;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.greenwave.work.auth.internal.Problems;
import com.greenwave.work.auth.internal.SignedIn;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Code;

import tools.jackson.databind.json.JsonMapper;

/**
 * Ends the session of a person who is no longer active, so a deactivation takes effect on the
 * next request. Constructed by SecurityConfig, not registered as a bean.
 */
public class ActiveAccountFilter extends OncePerRequestFilter {

	private final People people;
	private final JsonMapper json;

	public ActiveAccountFilter(People people, JsonMapper json) {
		this.people = people;
		this.json = json;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof SignedIn signedIn
				&& !people.isActive(signedIn.orgId(), signedIn.personId())) {
			var session = request.getSession(false);
			if (session != null) {
				session.invalidate();
			}
			SecurityContextHolder.clearContext();
			if (isSignInOrSignOut(request)) {
				chain.doFilter(request, response);
				return;
			}
			Problems.write(response, json, Code.UNAUTHORISED, "Sign in required");
			return;
		}
		chain.doFilter(request, response);
	}

	private static boolean isSignInOrSignOut(HttpServletRequest request) {
		return "/api/session".equals(request.getRequestURI())
				&& (HttpMethod.POST.matches(request.getMethod()) || HttpMethod.DELETE.matches(request.getMethod()));
	}
}
