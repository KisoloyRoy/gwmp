package com.greenwave.work.auth;

import java.util.Optional;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.greenwave.work.auth.internal.SignedIn;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

/** The person signed in to the current request. */
@Component
public class CurrentActor {

	public Optional<Actor> current() {
		var auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth == null || !auth.isAuthenticated()) {
			return Optional.empty();
		}
		if (auth.getPrincipal() instanceof SignedIn signedIn) {
			return Optional.of(new Actor(signedIn.orgId(), signedIn.personId()));
		}
		return Optional.empty();
	}

	public Actor require() {
		return current().orElseThrow(() -> new AppException(Code.UNAUTHORISED, "Sign in required"));
	}
}
