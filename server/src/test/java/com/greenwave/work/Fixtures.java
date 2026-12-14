package com.greenwave.work;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.groups.Groups;
import com.greenwave.work.groups.Kind;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.People;
import com.greenwave.work.setup.OrganisationSetup;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.tree.Items;

/** Test data builders. */
@TestComponent
public class Fixtures {

	public static final String PW = "correct-horse-battery";

	/** Organisation "A" with its admin, a member (Cy), a team and a small tree; see {@link #access()}. */
	public record AccessFixture(Actor admin, Actor cy, UUID team, UUID unit, UUID project, UUID task, UUID other) {
	}

	@Autowired
	OrganisationSetup setup;

	@Autowired
	People people;

	@Autowired
	Groups groups;

	@Autowired
	Items items;

	@Autowired
	JdbcClient jdbc;

	/** Creates an organisation and its admin (ann@name.test) through OrganisationSetup. */
	public Actor org(String name) {
		return setup.create(name, new NewPerson("Ann", "ann@" + name.toLowerCase() + ".test", PW, null));
	}

	/** Adds an ordinary person (no grants) to the admin's organisation. */
	public Actor person(Actor admin, String name, String email) {
		return new Actor(admin.orgId(), people.create(admin, new NewPerson(name, email, PW, null)));
	}

	/** Direct insert of a grant to one person; itemId null means the whole organisation. */
	public UUID grantPerson(Actor by, String roleName, UUID personId, UUID itemId) {
		return insertGrant(by, roleName, personId, null, itemId);
	}

	/** Direct insert of a grant to one group; itemId null means the whole organisation. */
	public UUID grantGroup(Actor by, String roleName, UUID groupId, UUID itemId) {
		return insertGrant(by, roleName, null, groupId, itemId);
	}

	/** The id of the role with this name in the actor's organisation. */
	public UUID roleId(Actor in, String roleName) {
		return jdbc.sql("select id from roles where org_id = ? and name = ?")
				.param(in.orgId()).param(roleName).query(UUID.class).single();
	}

	private UUID insertGrant(Actor by, String roleName, UUID personId, UUID groupId, UUID itemId) {
		var roleId = jdbc.sql("select id from roles where org_id = ? and name = ?")
				.param(by.orgId()).param(roleName).query(UUID.class).single();
		return jdbc.sql("""
				insert into grants(org_id, role_id, person_id, group_id, item_id, given_by)
				values (?, ?, ?, ?, ?, ?) returning id
				""")
				.param(by.orgId()).param(roleId).param(personId).param(groupId).param(itemId).param(by.personId())
				.query(UUID.class).single();
	}

	/**
	 * Organisation "A": admin Ann; Cy (cy@a.test) leads and belongs to team "Team"; the tree is
	 * unit > project > {task, other}, created by Ann, with no owners and no extra grants.
	 */
	public AccessFixture access() {
		var admin = org("A");
		var cy = person(admin, "Cy", "cy@a.test");
		var team = groups.create(admin, "Team", Kind.TEAM, cy.personId());
		groups.addMember(admin, team, cy.personId());
		var unit = items.create(admin, "Unit", null, null);
		var project = items.create(admin, "Project", unit, null);
		var task = items.create(admin, "Task", project, null);
		var other = items.create(admin, "Other", project, null);
		return new AccessFixture(admin, cy, team, unit, project, task, other);
	}
}
