package com.greenwave.work.auth;

import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.auth.internal.SignedIn;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@RestController
public class SessionController {

	public record SignInRequest(String email, String password) {

		/** Never print the password. */
		@Override
		public String toString() {
			return "SignInRequest[email=" + email + "]";
		}
	}

	public record MeView(UUID personId, UUID orgId, String name, String email, UUID managerId) {
	}

	private final People people;
	private final LoginAttempts attempts;
	private final CurrentActor current;
	private final SecurityContextRepository contexts;
	private final CsrfTokenRepository csrfTokens;

	SessionController(People people, LoginAttempts attempts, CurrentActor current,
			SecurityContextRepository contexts, CsrfTokenRepository csrfTokens) {
		this.people = people;
		this.attempts = attempts;
		this.current = current;
		this.contexts = contexts;
		this.csrfTokens = csrfTokens;
	}

	/** Sets the CSRF cookie so the single-page app can read it before its first write. */
	@GetMapping("/api/csrf")
	public ResponseEntity<Void> csrf(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
		token.getToken();
		csrfTokens.saveToken(token, request, response);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/api/session")
	public MeView signIn(@RequestBody(required = false) SignInRequest body,
			HttpServletRequest request, HttpServletResponse response) {
		if (body == null || isBlank(body.email()) || isBlank(body.password())) {
			throw new AppException(Code.INVALID, "Email and password are required");
		}
		var key = body.email().strip().toLowerCase(Locale.ROOT);
		if (attempts.locked(key)) {
			throw new AppException(Code.TOO_MANY, "Too many sign-in attempts. Try again later");
		}
		var signedIn = people.authenticate(body.email(), body.password());
		if (signedIn.isEmpty()) {
			attempts.failed(key);
			throw new AppException(Code.UNAUTHORISED, "Email or password is wrong");
		}
		attempts.succeeded(key);
		var actor = signedIn.get();

		request.getSession(true);
		request.changeSessionId();
		var principal = new SignedIn(actor.orgId(), actor.personId());
		var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null,
				AuthorityUtils.NO_AUTHORITIES);
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
		return view(actor);
	}

	@DeleteMapping("/api/session")
	public ResponseEntity<Void> signOut(HttpServletRequest request) {
		var session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/api/me")
	public MeView me() {
		return view(current.require());
	}

	private MeView view(Actor actor) {
		var person = people.get(actor, actor.personId());
		return new MeView(actor.personId(), actor.orgId(), person.name(), person.email(), person.managerId());
	}

	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}
}
