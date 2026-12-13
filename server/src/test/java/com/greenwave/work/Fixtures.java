package com.greenwave.work;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;

import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.Organisations;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;

/** Test data builders. */
@TestComponent
public class Fixtures {

	public static final String PW = "correct-horse-battery";

	@Autowired
	Organisations organisations;

	@Autowired
	People people;

	/** Creates an organisation and its admin (ann@name.test); Task 6 switches this to OrganisationSetup. */
	public Actor org(String name) {
		var orgId = organisations.create(name);
		var admin = people.addFirst(orgId,
				new NewPerson("Ann", "ann@" + name.toLowerCase() + ".test", PW, null));
		return new Actor(orgId, admin);
	}
}
