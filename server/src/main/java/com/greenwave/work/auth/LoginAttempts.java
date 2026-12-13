package com.greenwave.work.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Counts sign-in attempts per normalised email in memory. At most {@link #LIMIT} attempts may be
 * admitted for one email inside a sliding {@link #WINDOW}; an attempt is counted when it is
 * admitted, before its password is checked, so parallel requests cannot all slip past the limit.
 * A successful sign-in clears the email. The map never holds more than {@link #MAX_KEYS} emails:
 * expired entries are swept at most once per {@link #SWEEP_EVERY} when full, and if it is still
 * full the oldest entry is evicted. State is lost on restart, which is accepted for Plan 1.
 */
@Component
public class LoginAttempts {

	static final int LIMIT = 5;
	static final Duration WINDOW = Duration.ofMinutes(15);
	static final int MAX_KEYS = 10_000;
	static final Duration SWEEP_EVERY = Duration.ofSeconds(60);

	private final Clock clock;
	private final Map<String, Deque<Instant>> attempts = new LinkedHashMap<>(16, 0.75f, false) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> eldest) {
			return size() > MAX_KEYS;
		}
	};
	private Instant nextSweep = Instant.MIN;

	@Autowired
	public LoginAttempts() {
		this(Clock.systemUTC());
	}

	LoginAttempts(Clock clock) {
		this.clock = clock;
	}

	/**
	 * Reserves one attempt for this email. Returns false, without counting, when the email already
	 * has {@link #LIMIT} attempts in the window. Must be called before the password is checked.
	 */
	public synchronized boolean tryAcquire(String normalisedEmail) {
		var now = clock.instant();
		var cutoff = now.minus(WINDOW);
		var deque = attempts.get(normalisedEmail);
		if (deque == null) {
			if (attempts.size() >= MAX_KEYS && !now.isBefore(nextSweep)) {
				attempts.entrySet().removeIf(e -> {
					prune(e.getValue(), cutoff);
					return e.getValue().isEmpty();
				});
				nextSweep = now.plus(SWEEP_EVERY);
			}
			deque = new ArrayDeque<>();
			attempts.put(normalisedEmail, deque);
		}
		prune(deque, cutoff);
		if (deque.size() >= LIMIT) {
			return false;
		}
		deque.addLast(now);
		return true;
	}

	/** A correct password clears the email's attempts. */
	public synchronized void succeeded(String normalisedEmail) {
		attempts.remove(normalisedEmail);
	}

	/** Tests only. */
	synchronized void reset() {
		attempts.clear();
		nextSweep = Instant.MIN;
	}

	/** Tests only. */
	synchronized int size() {
		return attempts.size();
	}

	private static void prune(Deque<Instant> deque, Instant cutoff) {
		while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
			deque.pollFirst();
		}
	}
}
