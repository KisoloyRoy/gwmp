package com.greenwave.work.auth;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.DeferredCsrfToken;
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

	/** RFC 5321 limit for an address; longer input is refused before it reaches the throttle. */
	static final int MAX_EMAIL = 254;

	/** Longest password accepted at sign-in; bounds the Argon2 work one request can demand. */
	static final int MAX_PASSWORD = 1024;

	static final String XSRF_COOKIE = "XSRF-TOKEN";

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
	private final CookieSettings cookies;

	SessionController(People people, LoginAttempts attempts, CurrentActor current,
			SecurityContextRepository contexts, CsrfTokenRepository csrfTokens, CookieSettings cookies) {
		this.cookies = cookies;
		this.people = people;
		this.attempts = attempts;
		this.current = current;
		this.contexts = contexts;
		this.csrfTokens = csrfTokens;
	}

	/**
	 * Sets the XSRF-TOKEN cookie so the single-page app can read it before its first write. The
	 * raw token is taken from the cookie repository, not from the request attribute: with csrf.spa()
	 * the attribute holds the XOR-masked form, which the filter does not compare against the cookie.
	 */
	@GetMapping("/api/csrf")
	public ResponseEntity<Void> csrf(HttpServletRequest request, HttpServletResponse response) {
		var token = rawToken(request);
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(XSRF_COOKIE, token.getToken())
				.path("/").secure(cookies.secure()).sameSite("Lax").build().toString());
		return ResponseEntity.noContent().build();
	}

	/**
	 * The token CsrfFilter already holds for this request (so both Set-Cookie values match when the
	 * filter also writes it), else the cookie's token, else a new one.
	 */
	private CsrfToken rawToken(HttpServletRequest request) {
		if (request.getAttribute(DeferredCsrfToken.class.getName()) instanceof DeferredCsrfToken deferred) {
			return deferred.get();
		}
		var loaded = csrfTokens.loadToken(request);
		return loaded != null ? loaded : csrfTokens.generateToken(request);
	}

	@PostMapping("/api/session")
	public MeView signIn(@RequestBody(required = false) SignInRequest body,
			HttpServletRequest request, HttpServletResponse response) {
		if (body == null || isBlank(body.email()) || isBlank(body.password())) {
			throw new AppException(Code.INVALID, "Email and password are required");
		}
		if (body.email().length() > MAX_EMAIL) {
			throw new AppException(Code.INVALID, "Email is too long");
		}
		if (body.password().length() > MAX_PASSWORD) {
			throw new AppException(Code.INVALID, "Password is too long");
		}
		var key = People.normaliseEmail(body.email());
		if (!attempts.tryAcquire(key)) {
			throw new AppException(Code.TOO_MANY, "Too many sign-in attempts. Try again later");
		}
		var signedIn = people.authenticate(body.email(), body.password());
		if (signedIn.isEmpty()) {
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
