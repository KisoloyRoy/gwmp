package com.greenwave.work.auth;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.greenwave.work.auth.internal.SignedIn;
import com.greenwave.work.people.People;

/**
 * Ends the session of a person who is no longer active, so a deactivation takes effect on the
 * next request. The chain always continues: routes that need a person are then answered 401 by
 * AuthorizationFilter, and public routes (sign-in, CSRF bootstrap) work with a stale cookie.
 * Constructed by SecurityConfig, not registered as a bean.
 */
public class ActiveAccountFilter extends OncePerRequestFilter {

	private final People people;

	public ActiveAccountFilter(People people) {
		this.people = people;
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
		}
		chain.doFilter(request, response);
	}
}
