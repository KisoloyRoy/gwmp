package com.greenwave.work.access;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.shared.Actor;

/** Direct-SQL helpers for the Task 7a rule tests (they bypass the services on purpose). */
@TestComponent
class AccessFixtures {

	@Autowired JdbcClient jdbc;

	/** A role that is not one of the five defaults, inserted directly. */
	UUID customRole(Actor in, String name, Permission... permissions) {
		var csv = Arrays.stream(permissions).map(Permission::name).collect(Collectors.joining(","));
		return jdbc.sql("insert into roles(org_id, name, permissions) values (?, ?, cast(string_to_array(?, ',') as text[])) returning id")
				.param(in.orgId()).param(name).param(csv).query(UUID.class).single();
	}

	Set<Permission> permissions(UUID roleId) {
		var csv = jdbc.sql("select array_to_string(permissions, ',') from roles where id = ?")
				.param(roleId).query(String.class).single();
		var set = EnumSet.noneOf(Permission.class);
		if (!csv.isEmpty()) {
			Arrays.stream(csv.split(",")).map(Permission::valueOf).forEach(set::add);
		}
		return set;
	}

	/** The organisation-wide grant the setup gave to the first admin. */
	UUID seedGrant(Actor admin) {
		return jdbc.sql("select id from grants where org_id = ? and person_id = ? and item_id is null")
				.param(admin.orgId()).param(admin.personId()).query(UUID.class).single();
	}

	long grantCount() {
		return jdbc.sql("select count(*) from grants").query(Long.class).single();
	}

	long grantCount(UUID orgId) {
		return jdbc.sql("select count(*) from grants where org_id = ?").param(orgId).query(Long.class).single();
	}

	boolean grantExists(UUID grantId) {
		return jdbc.sql("select count(*) from grants where id = ?").param(grantId).query(Long.class).single() > 0;
	}

	/** Every activity row in every organisation. */
	long activityCount() {
		return jdbc.sql("select count(*) from activity").query(Long.class).single();
	}

	long activityCount(UUID entityId, String action) {
		return jdbc.sql("select count(*) from activity where entity_id = ? and action = ?")
				.param(entityId).param(action).query(Long.class).single();
	}

	/** Top-level keys of the single activity row's before ("before") or after ("after") json. */
	Set<String> keys(UUID entityId, String action, String column) {
		return new HashSet<>(jdbc.sql("select jsonb_object_keys(" + column(column) + ") from activity where entity_id = ? and action = ?")
				.param(entityId).param(action).query(String.class).list());
	}

	/** {@code before->>key} or {@code after->>key} of the single activity row. */
	String field(UUID entityId, String action, String column, String key) {
		return one(jdbc.sql("select " + column(column) + " ->> ? from activity where entity_id = ? and action = ?")
				.param(key).param(entityId).param(action).query(String.class).list());
	}

	/** The only element of a list that may hold null; fails unless there is exactly one row. */
	private static <T> T one(List<T> rows) {
		if (rows.size() != 1) {
			throw new AssertionError("expected exactly one activity row, found " + rows.size());
		}
		return rows.get(0);
	}

	boolean isNull(UUID entityId, String action, String column) {
		return jdbc.sql("select " + column(column) + " is null from activity where entity_id = ? and action = ?")
				.param(entityId).param(action).query(Boolean.class).single();
	}

	/** Elements of the json array {@code column->key}. */
	Set<String> array(UUID entityId, String action, String column, String key) {
		return new HashSet<>(jdbc.sql("select jsonb_array_elements_text(" + column(column) + " -> ?) from activity where entity_id = ? and action = ?")
				.param(key).param(entityId).param(action).query(String.class).list());
	}

	UUID activityActor(UUID entityId, String action) {
		return one(jdbc.sql("select actor_id from activity where entity_id = ? and action = ?")
				.param(entityId).param(action).query(UUID.class).list());
	}

	/** Deactivates without going through People (and so without any guard). */
	void deactivateDirectly(UUID personId) {
		jdbc.sql("update people set active = false where id = ?").param(personId).update();
	}

	boolean active(UUID personId) {
		return jdbc.sql("select active from people where id = ?").param(personId).query(Boolean.class).single();
	}

	boolean member(UUID groupId, UUID personId) {
		return jdbc.sql("select count(*) from group_members where group_id = ? and person_id = ?")
				.param(groupId).param(personId).query(Long.class).single() > 0;
	}

	private static String column(String column) {
		if (!column.equals("before") && !column.equals("after")) {
			throw new IllegalArgumentException(column);
		}
		return column;
	}
}
