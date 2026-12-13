package com.greenwave.work.people;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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
		return insert(actor.orgId(), actor.personId(), p, Code.INVALID);
	}

	/**
	 * As {@link #create(Actor, NewPerson)}, but an unknown manager, or one in another organisation, is
	 * NOT_FOUND ("Person not found"), still checked after the input validation. Used by the REST route.
	 */
	@Transactional
	public UUID createUnderManager(Actor actor, NewPerson p) {
		return insert(actor.orgId(), actor.personId(), p, Code.NOT_FOUND);
	}

	/** First admin of a new organisation; there is no signed-in person yet. Used only by setup. */
	@Transactional
	public UUID addFirst(UUID orgId, NewPerson p) {
		return insert(orgId, null, p, Code.INVALID);
	}

	private UUID insert(UUID orgId, UUID actorId, NewPerson p, Code missingManager) {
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
			throw missingManager == Code.NOT_FOUND ? new AppException(Code.NOT_FOUND, "Person not found")
					: new AppException(Code.INVALID, "Manager not found");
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
				.param(orgId).param(csv(ids))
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
				.param(orgId).param(csv(ids)).query(UUID.class).list());
	}

	private static String csv(Collection<UUID> ids) {
		return ids.stream().filter(Objects::nonNull).map(UUID::toString)
				.collect(Collectors.joining(","));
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
		return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
	}
}
