package com.greenwave.work.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Counts failed sign-ins per normalised email in memory. Five failures inside a sliding
 * fifteen-minute window lock that email. Lost on restart, which is accepted for Plan 1.
 */
@Component
public class LoginAttempts {

	static final int LIMIT = 5;
	static final Duration WINDOW = Duration.ofMinutes(15);
	static final int MAX_KEYS = 10_000;

	private final Clock clock;
	private final Map<String, Deque<Instant>> failures = new HashMap<>();

	@Autowired
	public LoginAttempts() {
		this(Clock.systemUTC());
	}

	LoginAttempts(Clock clock) {
		this.clock = clock;
	}

	public synchronized boolean locked(String normalisedEmail) {
		var recent = recent(normalisedEmail, clock.instant());
		return recent != null && recent.size() >= LIMIT;
	}

	public synchronized void failed(String normalisedEmail) {
		var now = clock.instant();
		if (failures.size() > MAX_KEYS) {
			var cutoff = now.minus(WINDOW);
			failures.entrySet().removeIf(e -> {
				prune(e.getValue(), cutoff);
				return e.getValue().isEmpty();
			});
		}
		var deque = failures.computeIfAbsent(normalisedEmail, k -> new ArrayDeque<>());
		prune(deque, now.minus(WINDOW));
		deque.addLast(now);
	}

	public synchronized void succeeded(String normalisedEmail) {
		failures.remove(normalisedEmail);
	}

	/** Tests only. */
	public synchronized void reset() {
		failures.clear();
	}

	private Deque<Instant> recent(String key, Instant now) {
		var deque = failures.get(key);
		if (deque == null) {
			return null;
		}
		prune(deque, now.minus(WINDOW));
		if (deque.isEmpty()) {
			failures.remove(key);
			return null;
		}
		return deque;
	}

	private static void prune(Deque<Instant> deque, Instant cutoff) {
		while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
			deque.pollFirst();
		}
	}
}
