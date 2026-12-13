package com.greenwave.work.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.IntegrationTest;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.shared.Code;

class OrganisationSetupTest extends IntegrationTest {

	@Autowired OrganisationSetup setup;
	@Autowired JdbcClient jdbc;

	private String perms(UUID org, String role) {
		return jdbc.sql("select array_to_string(array(select unnest(permissions) order by 1), ',') from roles where org_id = ? and name = ?")
				.param(org).param(role).query(String.class).single();
	}

	@Test void seedsFiveRolesAndGrantsAdminOrganisationWide() {
		var a = setup.create("Acme", new NewPerson("Ann", "ann@acme.test", "correct-horse-battery", null));
		assertThat(jdbc.sql("select count(*) from roles where org_id = ?").param(a.orgId()).query(Long.class).single())
				.isEqualTo(5);
		assertThat(perms(a.orgId(), "Admin")).isEqualTo(
				"ACCESS_MANAGE,MONEY_VIEW,ORG_MANAGE,REPORT_APPROVE,WORK_CREATE,WORK_EDIT,WORK_VIEW");
		assertThat(perms(a.orgId(), "Project Manager"))
				.isEqualTo("ACCESS_MANAGE,REPORT_APPROVE,WORK_CREATE,WORK_EDIT,WORK_VIEW");
		assertThat(perms(a.orgId(), "Team Lead")).isEqualTo("REPORT_APPROVE,WORK_CREATE,WORK_EDIT,WORK_VIEW");
		assertThat(perms(a.orgId(), "Contributor")).isEqualTo("WORK_CREATE,WORK_EDIT,WORK_VIEW");
		assertThat(perms(a.orgId(), "Viewer")).isEqualTo("WORK_VIEW");
		var grants = jdbc.sql("""
				select g.person_id, g.item_id, g.given_by, r.name from grants g join roles r on r.id = g.role_id
				where g.org_id = ?""").param(a.orgId()).query().listOfRows();
		assertThat(grants).hasSize(1);
		Map<String, Object> g = grants.getFirst();
		assertThat(g.get("name")).isEqualTo("Admin");
		assertThat(g.get("person_id")).isEqualTo(a.personId());
		assertThat(g.get("given_by")).isEqualTo(a.personId());
		assertThat(g.get("item_id")).isNull();
	}

	@Test void logsEverythingWithNoActorInTheSameTransaction() {
		var a = setup.create("Acme", new NewPerson("Ann", "ann@acme.test", "correct-horse-battery", null));
		List<String> entities = jdbc.sql("select entity || ':' || action from activity where org_id = ? and actor_id is null order by at, id")
				.param(a.orgId()).query(String.class).list();
		assertThat(entities).contains("organisation:create", "person:create", "grant:create")
				.filteredOn("role:create"::equals).hasSize(5);
	}

	@Test void aTakenEmailRollsBackTheWholeOrganisation() {
		setup.create("Acme", new NewPerson("Ann", "ann@acme.test", "correct-horse-battery", null));
		assertThatThrownBy(() -> setup.create("Other", new NewPerson("Ann", "ANN@acme.test", "correct-horse-battery", null)))
				.extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(jdbc.sql("select count(*) from organisations where name = 'Other'").query(Long.class).single()).isZero();
		assertThat(jdbc.sql("select count(*) from roles").query(Long.class).single()).isEqualTo(5);
	}
}
