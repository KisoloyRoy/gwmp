package com.greenwave.work.people;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;
import com.greenwave.work.shared.Csv;

@Service
public class People {

	static final int MIN_PASSWORD = 12;

	private static final String COLUMNS = "id, name, email, manager_id, active";

	/** Longest wait for a hashing slot before a sign-in or a new password is refused with 429. */
	static final Duration HASH_WAIT = Duration.ofSeconds(2);

	private final String dummyHash;
	private final Semaphore hashing;
	private final Duration hashWait;
	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final PasswordEncoder encoder;
	private final TransactionTemplate tx;
	private final ObjectProvider<DeactivationGuard> guards;

	@Autowired
	People(JdbcClient jdbc, ActivityLog log, PasswordEncoder encoder, ObjectProvider<DeactivationGuard> guards,
			PlatformTransactionManager txManager) {
		this(jdbc, log, encoder, guards, new TransactionTemplate(txManager), Math.max(2, Runtime.getRuntime().availableProcessors()), HASH_WAIT);
	}

	/** Test seam: the number of concurrent hashing slots and how long to wait for one. */
	People(JdbcClient jdbc, ActivityLog log, PasswordEncoder encoder, ObjectProvider<DeactivationGuard> guards,
			TransactionTemplate tx, int permits, Duration hashWait) {
		this.hashing = new Semaphore(permits);
		this.hashWait = hashWait;
		this.jdbc = jdbc;
		this.log = log;
		this.encoder = encoder;
		this.guards = guards;
		this.tx = tx;
		this.dummyHash = encoder.encode("dummy-password-for-timing");
	}

	/**
	 * Adds a person to the actor's organisation. An unknown manager, or one in another organisation,
	 * is NOT_FOUND ("Person not found"), checked after the input validation.
	 */
	public UUID create(Actor actor, NewPerson p) {
		return insert(actor.orgId(), actor.personId(), p);
	}

	/**
	 * First admin of a new organisation; there is no signed-in person yet. Used only by setup, whose
	 * own transaction this joins; hashing inside that one-time transaction is acceptable.
	 */
	public UUID addFirst(UUID orgId, NewPerson p) {
		return insert(orgId, null, p);
	}

	/**
	 * Validates, hashes outside any transaction (so no connection is held while waiting for a hashing
	 * slot), then does the database work in one transaction.
	 */
	private UUID insert(UUID orgId, UUID actorId, NewPerson p) {
		if (p == null || p.name() == null || p.name().isBlank()) {
			throw new AppException(Code.INVALID, "Name is required");
		}
		var email = normaliseEmail(p.email());
		if (email.isEmpty() || !email.contains("@") || !isPlainEmail(p.email())) {
			throw new AppException(Code.INVALID, "A valid email is required");
		}
		if (p.password() == null || p.password().length() < MIN_PASSWORD) {
			throw new AppException(Code.INVALID, "Password must be at least " + MIN_PASSWORD + " characters");
		}
		var passwordHash = hash(p.password());
		return tx.execute(status -> store(orgId, actorId, p, email, passwordHash));
	}

	private UUID store(UUID orgId, UUID actorId, NewPerson p, String email, String passwordHash) {
		if (p.managerId() != null && !exists(orgId, p.managerId())) {
			throw new AppException(Code.NOT_FOUND, "Person not found");
		}
		if (jdbc.sql("select count(*) from people where email = ?").param(email).query(Long.class).single() > 0) {
			throw new AppException(Code.CONFLICT, "That email is already in use");
		}
		UUID id;
		try {
			id = jdbc.sql("""
					insert into people(org_id, name, email, password_hash, manager_id)
					values (?, ?, ?, ?, ?) returning id
					""")
					.param(orgId).param(p.name().trim()).param(email)
					.param(passwordHash).param(p.managerId())
					.query(UUID.class).single();
		}
		catch (DuplicateKeyException e) {
			throw new AppException(Code.CONFLICT, "That email is already in use");
		}
		catch (DataIntegrityViolationException e) {
			// never echo the database message: it can hold row data
			throw new AppException(Code.INVALID, "That person could not be saved");
		}
		log.record(orgId, actorId, "person", id, "create", null, view(orgId, id));
		return id;
	}

	/** The people of the actor's organisation, active first, then by name. Open to any actor of it. */
	@Transactional(readOnly = true)
	public java.util.List<PersonView> list(Actor actor) {
		return jdbc.sql("select " + COLUMNS + " from people where org_id = ? order by active desc, name, id")
				.param(actor.orgId())
				.query((rs, n) -> new PersonView(rs.getObject("id", UUID.class), rs.getString("name"),
						rs.getString("email"), rs.getObject("manager_id", UUID.class), rs.getBoolean("active")))
				.list();
	}

	@Transactional(readOnly = true)
	public PersonView get(Actor actor, UUID id) {
		return find(actor.orgId(), id).orElseThrow(() -> new AppException(Code.NOT_FOUND, "Person not found"));
	}

	@Transactional
	public void deactivate(Actor actor, UUID id) {
		var before = get(actor, id);
		if (!before.active()) {
			return;
		}
		guards.orderedStream().forEach(g -> g.check(actor.orgId(), id));
		// conditional: a concurrent deactivation that committed first leaves nothing to do here
		var changed = jdbc.sql("update people set active = false where id = ? and org_id = ? and active")
				.param(id).param(actor.orgId()).update();
		if (changed == 0) {
			return;
		}
		log.record(actor, "person", id, "deactivate", before, view(actor.orgId(), id));
	}

	/**
	 * Verifies an email and password. Does the same hashing work whether or not the person exists
	 * or is active, so timing does not reveal which emails are registered. Not transactional: the
	 * lookup borrows and returns its connection before any hashing wait.
	 */
	public Optional<Actor> authenticate(String email, String rawPassword) {
		var raw = rawPassword == null ? "" : rawPassword;
		var found = isPlainEmail(email) ? findCredentials(email) : Optional.<Credentials>empty();
		if (found.isEmpty()) {
			verify(raw, dummyHash);
			return Optional.empty();
		}
		var c = found.get();
		var matches = verify(raw, c.passwordHash());
		if (!c.active() || !matches) {
			return Optional.empty();
		}
		return Optional.of(new Actor(c.orgId(), c.personId()));
	}

	/** Looks up by email (trimmed, lower-cased); the hash must never leave the sign-in code. */
	@Transactional(readOnly = true)
	Optional<Credentials> findCredentials(String email) {
		return jdbc.sql("select id, org_id, password_hash, active from people where email = ?")
				.param(normaliseEmail(email))
				.query((rs, n) -> new Credentials(rs.getObject("id", UUID.class), rs.getObject("org_id", UUID.class),
						rs.getString("password_hash"), rs.getBoolean("active")))
				.optional();
	}

	/** True only while the person exists in that organisation and is active. */
	@Transactional(readOnly = true)
	public boolean isActive(UUID orgId, UUID personId) {
		return find(orgId, personId).map(PersonView::active).orElse(false);
	}

	/**
	 * Names of the given people that exist in the organisation (active or not); ids that are absent
	 * or in another organisation are omitted. Null or empty input -> empty map.
	 */
	@Transactional(readOnly = true)
	public Map<UUID, String> names(UUID orgId, Collection<UUID> ids) {
		if (ids == null || ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				select id, name from people
				where org_id = ? and id = any(cast(string_to_array(?, ',') as uuid[]))
				""")
				.param(orgId).param(Csv.ids(ids))
				.query((rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("name"))).list()
				.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
						(a, b) -> a, HashMap::new));
	}

	/**
	 * The subset of ids that exist in the organisation and are active. Null or empty input -> empty
	 * set. Used by access.LastAdmins to count organisation admins.
	 */
	@Transactional(readOnly = true)
	public Set<UUID> activeAmong(UUID orgId, Collection<UUID> ids) {
		if (ids == null || ids.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(jdbc.sql("""
				select id from people
				where org_id = ? and active and id = any(cast(string_to_array(?, ',') as uuid[]))
				""")
				.param(orgId).param(Csv.ids(ids)).query(UUID.class).list());
	}

	private PersonView view(UUID orgId, UUID id) {
		return find(orgId, id).orElseThrow();
	}

	private Optional<PersonView> find(UUID orgId, UUID id) {
		return jdbc.sql("select " + COLUMNS + " from people where id = ? and org_id = ?")
				.param(id).param(orgId)
				.query((rs, n) -> new PersonView(rs.getObject("id", UUID.class), rs.getString("name"),
						rs.getString("email"), rs.getObject("manager_id", UUID.class), rs.getBoolean("active")))
				.optional();
	}

	private boolean exists(UUID orgId, UUID id) {
		return find(orgId, id).isPresent();
	}

	/**
	 * The one email normaliser: trimmed and lower-cased (ROOT locale). Used for the sign-in throttle
	 * key, for storage and for lookup, so all three always agree. Null gives "".
	 */
	public static String normaliseEmail(String email) {
		return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
	}

	/**
	 * True when the email holds only printable ASCII. Control characters (some of which trim()
	 * removes) and non-ASCII letters (whose lower-casing Java and PostgreSQL may disagree on) are
	 * refused at person creation and never match at sign-in.
	 */
	public static boolean isPlainEmail(String email) {
		if (email == null) {
			return false;
		}
		for (int i = 0; i < email.length(); i++) {
			var c = email.charAt(i);
			if (Character.isISOControl(c) || c > 0x7E) {
				return false;
			}
		}
		return true;
	}

	/** Test seam. */
	Semaphore hashingSlots() {
		return hashing;
	}

	private String hash(String raw) {
		return withSlot(() -> encoder.encode(raw));
	}

	private boolean verify(String raw, String hash) {
		return withSlot(() -> encoder.matches(raw, hash));
	}

	/** Runs one Argon2 operation inside a bounded number of concurrent ones; 429 if none frees up. */
	private <T> T withSlot(Supplier<T> work) {
		boolean got;
		try {
			got = hashing.tryAcquire(hashWait.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AppException(Code.TOO_MANY, "Too many sign-in attempts; try again shortly");
		}
		if (!got) {
			throw new AppException(Code.TOO_MANY, "Too many sign-in attempts; try again shortly");
		}
		try {
			return work.get();
		}
		finally {
			hashing.release();
		}
	}
}
