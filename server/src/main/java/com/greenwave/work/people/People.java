package com.greenwave.work.people;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Service
public class People {

	static final int MIN_PASSWORD = 12;

	private static final String COLUMNS = "id, name, email, manager_id, active";

	private final String dummyHash;
	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final PasswordEncoder encoder;
	private final ObjectProvider<DeactivationGuard> guards;

	People(JdbcClient jdbc, ActivityLog log, PasswordEncoder encoder, ObjectProvider<DeactivationGuard> guards) {
		this.jdbc = jdbc;
		this.log = log;
		this.encoder = encoder;
		this.guards = guards;
		this.dummyHash = encoder.encode("dummy-password-for-timing");
	}

	@Transactional
	public UUID create(Actor actor, NewPerson p) {
		return insert(actor.orgId(), actor.personId(), p);
	}

	/** First admin of a new organisation; there is no signed-in person yet. Used only by setup. */
	@Transactional
	public UUID addFirst(UUID orgId, NewPerson p) {
		return insert(orgId, null, p);
	}

	private UUID insert(UUID orgId, UUID actorId, NewPerson p) {
		if (p == null || p.name() == null || p.name().isBlank()) {
			throw new AppException(Code.INVALID, "Name is required");
		}
		var email = normalise(p.email());
		if (email.isEmpty() || !email.contains("@")) {
			throw new AppException(Code.INVALID, "A valid email is required");
		}
		if (p.password() == null || p.password().length() < MIN_PASSWORD) {
			throw new AppException(Code.INVALID, "Password must be at least " + MIN_PASSWORD + " characters");
		}
		if (p.managerId() != null && !exists(orgId, p.managerId())) {
			throw new AppException(Code.INVALID, "Manager not found");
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
					.param(encoder.encode(p.password())).param(p.managerId())
					.query(UUID.class).single();
		}
		catch (DuplicateKeyException e) {
			throw new AppException(Code.CONFLICT, "That email is already in use");
		}
		log.record(orgId, actorId, "person", id, "create", null, view(orgId, id));
		return id;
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
		jdbc.sql("update people set active = false where id = ? and org_id = ?")
				.param(id).param(actor.orgId()).update();
		log.record(actor, "person", id, "deactivate", before, view(actor.orgId(), id));
	}

	/**
	 * Verifies an email and password. Does the same hashing work whether or not the person exists
	 * or is active, so timing does not reveal which emails are registered.
	 */
	@Transactional(readOnly = true)
	public Optional<Actor> authenticate(String email, String rawPassword) {
		var raw = rawPassword == null ? "" : rawPassword;
		var found = findCredentials(email);
		if (found.isEmpty()) {
			encoder.matches(raw, dummyHash);
			return Optional.empty();
		}
		var c = found.get();
		var matches = encoder.matches(raw, c.passwordHash());
		if (!c.active() || !matches) {
			return Optional.empty();
		}
		return Optional.of(new Actor(c.orgId(), c.personId()));
	}

	/** Looks up by email (trimmed, lower-cased); the hash must never leave the sign-in code. */
	@Transactional(readOnly = true)
	Optional<Credentials> findCredentials(String email) {
		return jdbc.sql("select id, org_id, password_hash, active from people where email = ?")
				.param(normalise(email))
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
	 * Task 7a skeleton. Names of the given people that exist in the organisation (active or not);
	 * ids that are absent or in another organisation are omitted. Null or empty input -> empty map.
	 * One query: {@code id = any(cast(string_to_array(?, ',') as uuid[])) and org_id = ?}.
	 */
	public Map<UUID, String> names(UUID orgId, Collection<UUID> ids) {
		throw new UnsupportedOperationException("task 7a");
	}

	/**
	 * Task 7a skeleton. The subset of ids that exist in the organisation and are active. Null or
	 * empty input -> empty set. Used by access.LastAdmins to count organisation admins.
	 */
	public Set<UUID> activeAmong(UUID orgId, Collection<UUID> ids) {
		throw new UnsupportedOperationException("task 7a");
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

	private static String normalise(String email) {
		return email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
	}
}
