package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.shared.Code;
import com.greenwave.work.tree.Items;

@Import(Fixtures.class)
class AccessTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired Access access;
	@Autowired Groups groups;
	@Autowired Items items;
	@Autowired JdbcClient jdbc;

	private void own(UUID item, UUID person) {
		jdbc.sql("update work_items set owner_id = ? where id = ?").params(person, item).update();
	}

	@Test void defaultIsNothingAndGroupGrantsFlowDown() {
		var f = fx.access(); // org A; unit > project > {task, other}; cy is in team
		assertThat(access.can(f.cy(), WORK_VIEW, f.project())).isFalse();
		jdbc.sql("update work_items set owner_id = ? where id = ?").params(f.cy().personId(), f.task()).update();
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isFalse();
		fx.grantGroup(f.admin(), "Contributor", f.team(), f.project());
		assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, f.unit())).isFalse();
		assertThat(access.can(f.cy(), MONEY_VIEW, f.other())).isFalse();
	}

	@Test void anotherOrganisationsAdminGetsNothing() {
		var f = fx.access(); var b = fx.org("B");
		assertThat(access.can(b, WORK_VIEW, f.project())).isFalse();
		for (var p : Permission.values()) {
			assertThat(access.can(b, p, f.project())).as(p.name()).isFalse();
			assertThat(access.can(b, p, f.unit())).as(p.name()).isFalse();
		}
		assertThat(access.can(b, WORK_VIEW, null)).isTrue(); // B's own admin is still admin of B
	}

	@Test void aGrantInOneOrganisationNeverReachesAnother() {
		var f = fx.access(); var b = fx.org("B");
		// even a grant row naming B's admin on A's item (forged, bypassing the API) is org-filtered
		var role = jdbc.sql("select id from roles where org_id = ? and name = 'Admin'").param(f.admin().orgId())
				.query(UUID.class).single();
		jdbc.sql("""
				insert into grants(org_id, role_id, person_id, item_id, given_by) values (?, ?, ?, ?, ?)
				""").params(f.admin().orgId(), role, b.personId(), f.project(), f.admin().personId()).update();
		assertThat(access.can(b, WORK_VIEW, f.project())).isFalse();
	}

	@Test void aNullItemIsSatisfiedOnlyByOrganisationWideGrants() {
		var f = fx.access();
		assertThat(access.can(f.admin(), ORG_MANAGE, null)).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, null)).isFalse();
		fx.grantPerson(f.admin(), "Admin", f.cy().personId(), f.project()); // item-scoped admin
		assertThat(access.can(f.cy(), ORG_MANAGE, f.task())).isTrue();
		assertThat(access.can(f.cy(), ORG_MANAGE, null)).isFalse();
		fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), null); // organisation-wide
		assertThat(access.can(f.cy(), WORK_VIEW, null)).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, f.unit())).isTrue();
		assertThat(access.can(f.cy(), WORK_EDIT, null)).isFalse();
	}

	@Test void ownerRuleCoversThatItemOnlyAndOnlyViewAndEdit() {
		var f = fx.access();
		own(f.project(), f.cy().personId());
		assertThat(access.can(f.cy(), WORK_VIEW, f.project())).isTrue();
		assertThat(access.can(f.cy(), WORK_EDIT, f.project())).isTrue();
		assertThat(access.can(f.cy(), WORK_CREATE, f.project())).isFalse();
		assertThat(access.can(f.cy(), REPORT_APPROVE, f.project())).isFalse();
		assertThat(access.can(f.cy(), MONEY_VIEW, f.project())).isFalse();
		assertThat(access.can(f.cy(), ACCESS_MANAGE, f.project())).isFalse();
		assertThat(access.can(f.cy(), WORK_VIEW, f.task())).isFalse();   // descendants
		assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isFalse();
		assertThat(access.can(f.cy(), WORK_VIEW, f.unit())).isFalse();   // ancestors
		assertThat(access.can(f.cy(), WORK_VIEW, null)).isFalse();
	}

	@Test void ownerRuleIsNotGrantedToSomeoneElse() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		own(f.task(), f.cy().personId());
		assertThat(access.can(dee, WORK_VIEW, f.task())).isFalse();
	}

	@Test void personGrantFlowsDownNotUpOrSideways() {
		var f = fx.access();
		fx.grantPerson(f.admin(), "Team Lead", f.cy().personId(), f.project());
		assertThat(access.can(f.cy(), REPORT_APPROVE, f.project())).isTrue();
		assertThat(access.can(f.cy(), REPORT_APPROVE, f.task())).isTrue();
		assertThat(access.can(f.cy(), REPORT_APPROVE, f.unit())).isFalse();
		assertThat(access.can(f.cy(), ACCESS_MANAGE, f.task())).isFalse();
		// a sibling subtree is not covered
		var sibling = items.create(f.admin(), "Sibling", f.unit(), null);
		assertThat(access.can(f.cy(), WORK_VIEW, sibling)).isFalse();
	}

	@Test void groupGrantReachesMembersOnlyAndRevokingMembershipRemovesIt() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantGroup(f.admin(), "Contributor", f.team(), f.project());
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue();
		assertThat(access.can(dee, WORK_EDIT, f.task())).isFalse();
		groups.addMember(f.admin(), f.team(), dee.personId());
		assertThat(access.can(dee, WORK_EDIT, f.task())).isTrue();
		groups.removeMember(f.admin(), f.team(), dee.personId());
		assertThat(access.can(dee, WORK_EDIT, f.task())).isFalse();
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue(); // others keep theirs
	}

	@Test void permissionsOnlyAddThereAreNoDenyRules() {
		var f = fx.access();
		fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), f.project());
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isFalse();
		fx.grantGroup(f.admin(), "Contributor", f.team(), f.task()); // a second, narrower grant adds
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, f.task())).isTrue();
		assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isTrue();   // the Viewer grant is not taken away
		assertThat(access.can(f.cy(), WORK_EDIT, f.other())).isFalse();
	}

	@Test void unknownItemOrNullActorIsFalse() {
		var f = fx.access();
		assertThat(access.can(f.admin(), WORK_VIEW, UUID.randomUUID())).isFalse();
		assertThat(access.can(null, WORK_VIEW, f.project())).isFalse();
	}

	@Test void requireAnswersNotFoundThenForbiddenThenNothing() {
		var f = fx.access(); var b = fx.org("B");
		assertThatThrownBy(() -> access.require(b, WORK_VIEW, f.project()))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> access.require(f.admin(), WORK_VIEW, UUID.randomUUID()))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> access.require(f.cy(), WORK_VIEW, f.project()))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> access.require(f.cy(), ORG_MANAGE, null))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		access.require(f.admin(), WORK_VIEW, f.project());
		access.require(f.admin(), ORG_MANAGE, null);
	}

	@Test void aGroupGrantInOneOrganisationDoesNotLeakToAnotherOrganisationsAdmin() {
		var f = fx.access(); var b = fx.org("B");
		// B's admin holding a forged membership of A's team still gets nothing in A
		fx.grantGroup(f.admin(), "Admin", f.team(), null);
		assertThat(access.can(b, WORK_VIEW, f.project())).isFalse();
		assertThat(access.can(f.cy(), ORG_MANAGE, null)).isTrue(); // sanity: A's team member is admin of A
	}
}
