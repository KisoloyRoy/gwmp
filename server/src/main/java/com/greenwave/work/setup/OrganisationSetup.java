package com.greenwave.work.setup;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.access.Grants;
import com.greenwave.work.access.Roles;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.Organisations;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;

/** Creates an organisation with its default roles and its first admin, all in one transaction. */
@Service
public class OrganisationSetup {

	private final Organisations organisations;
	private final People people;
	private final Roles roles;
	private final Grants grants;

	OrganisationSetup(Organisations organisations, People people, Roles roles, Grants grants) {
		this.organisations = organisations;
		this.people = people;
		this.roles = roles;
		this.grants = grants;
	}

	@Transactional
	public Actor create(String orgName, NewPerson admin) {
		var orgId = organisations.create(orgName);
		var personId = people.addFirst(orgId, admin);
		var roleIds = roles.seedDefaults(orgId);
		grants.seedFirstAdmin(orgId, roleIds.get("Admin"), personId);
		return new Actor(orgId, personId);
	}
}
