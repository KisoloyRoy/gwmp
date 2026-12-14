package com.greenwave.work.groups;

import static com.greenwave.work.Fixtures.PW;
import static com.greenwave.work.groups.Kind.CUSTOM;
import static com.greenwave.work.groups.Kind.TEAM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Import(Fixtures.class)
class GroupsTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired Groups groups;
	@Autowired People people;
	@Autowired JdbcClient jdbc;

	@MockitoBean MembershipGuard guard;

	@Test void teamNeedsALeadAndStaysInItsOrganisation() {
		var a = fx.org("A"); var b = fx.org("B");
		assertThatThrownBy(() -> groups.create(a, "T", TEAM, null)).extracting("code").isEqualTo(Code.INVALID);
		var g = groups.create(a, "T", TEAM, a.personId());
		groups.addMember(a, g, a.personId());
		groups.addMember(a, g, a.personId());
		assertThat(groups.of(a, a.personId())).containsExactly(g);
		assertThatThrownBy(() -> groups.addMember(a, g, b.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void aLeadIsNotAddedAsAMemberAutomatically() {
		var a = fx.org("A");
		var g = groups.create(a, "T", TEAM, a.personId());
		assertThat(groups.of(a, a.personId())).isEmpty();
		assertThat(groups.get(a, g).memberIds()).isEmpty();
		assertThat(groups.get(a, g).leadId()).isEqualTo(a.personId());
	}

	@Test void aCustomGroupNeedsNoLead() {
		var a = fx.org("A");
		var g = groups.create(a, "Pilot", CUSTOM, null);
		assertThat(groups.get(a, g).kind()).isEqualTo(CUSTOM);
		assertThat(groups.get(a, g).leadId()).isNull();
	}

	@Test void blankNameOrMissingKindIsInvalid() {
		var a = fx.org("A");
		assertThatThrownBy(() -> groups.create(a, " ", CUSTOM, null)).extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> groups.create(a, "X", null, null)).extracting("code").isEqualTo(Code.INVALID);
	}

	@Test void aLeadFromAnotherOrganisationIsNotFound() {
		var a = fx.org("A"); var b = fx.org("B");
		assertThatThrownBy(() -> groups.create(a, "T", TEAM, b.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void duplicateNameInTheSameOrganisationIsConflict() {
		var a = fx.org("A");
		groups.create(a, "Same", CUSTOM, null);
		assertThatThrownBy(() -> groups.create(a, "Same", CUSTOM, null)).extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void sameNameInAnotherOrganisationIsAllowed() {
		var a = fx.org("A"); var b = fx.org("B");
		groups.create(a, "Same", CUSTOM, null);
		assertThat(groups.create(b, "Same", CUSTOM, null)).isNotNull();
	}

	@Test void addingAMemberWritesOneActivityRowOnlyWhenInserted() {
		var a = fx.org("A");
		var cy = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var g = groups.create(a, "Pilot", CUSTOM, null);
		groups.addMember(a, g, cy);
		groups.addMember(a, g, cy);
		var n = jdbc.sql("select count(*) from activity where entity = 'group' and entity_id = ? and action = 'add_member'")
				.param(g).query(Long.class).single();
		assertThat(n).isEqualTo(1);
	}

	@Test void removingAMemberRunsTheGuardAndIsALoggedNoOpWhenAbsent() {
		var a = fx.org("A");
		var cy = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var g = groups.create(a, "Pilot", CUSTOM, null);
		groups.removeMember(a, g, cy);
		org.mockito.Mockito.verifyNoInteractions(guard);
		groups.addMember(a, g, cy);
		groups.removeMember(a, g, cy);
		Mockito.verify(guard).beforeRemove(a.orgId(), g, cy);
		assertThat(groups.of(a, cy)).isEmpty();
		var n = jdbc.sql("select count(*) from activity where entity_id = ? and action = 'remove_member'")
				.param(g).query(Long.class).single();
		assertThat(n).isEqualTo(1);
	}

	@Test void aRefusingGuardKeepsTheMember() {
		var a = fx.org("A");
		var cy = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var g = groups.create(a, "Pilot", CUSTOM, null);
		groups.addMember(a, g, cy);
		Mockito.doThrow(new AppException(Code.CONFLICT, "last admin")).when(guard).beforeRemove(a.orgId(), g, cy);
		assertThatThrownBy(() -> groups.removeMember(a, g, cy)).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(groups.of(a, cy)).containsExactly(g);
	}

	@Test void anotherOrganisationCannotReadOrChangeAGroup() {
		var a = fx.org("A"); var b = fx.org("B");
		var g = groups.create(a, "Pilot", CUSTOM, null);
		assertThatThrownBy(() -> groups.get(b, g)).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> groups.addMember(b, g, b.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> groups.removeMember(b, g, b.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThat(groups.of(b, b.personId())).isEmpty();
	}

	@Test void listAndMembersAndNamesAreScopedAndOrdered() {
		var a = fx.org("A"); var b = fx.org("B");
		var cy = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var zed = people.create(a, new NewPerson("Zed", "zed@a.test", PW, null));
		var beta = groups.create(a, "Beta", CUSTOM, null);
		var alpha = groups.create(a, "Alpha", CUSTOM, null);
		groups.create(b, "Foreign", CUSTOM, null);
		groups.addMember(a, alpha, cy);
		groups.addMember(a, beta, zed);
		assertThat(groups.list(a)).extracting(GroupView::name).containsExactly("Alpha", "Beta");
		assertThat(groups.members(a.orgId(), List.of(alpha, beta))).containsExactlyInAnyOrder(cy, zed);
		assertThat(groups.members(a.orgId(), List.of())).isEmpty();
		assertThat(groups.names(a.orgId(), List.of(alpha, UUID.randomUUID())))
				.containsExactly(Map.entry(alpha, "Alpha"));
		assertThat(groups.members(b.orgId(), List.of(alpha))).isEmpty();
	}

	@Test void groupsTableNameIsUsableUnquoted() {
		assertThat(jdbc.sql("select count(*) from groups").query(Long.class).single()).isZero();
	}

	@Test void anInactiveLeadIsInvalidAfterTheNotFoundChecks() {
		var a = fx.org("A");
		var cy = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		people.deactivate(a, cy);
		assertThatThrownBy(() -> groups.create(a, "T", Kind.TEAM, cy)).extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> groups.create(a, "T", Kind.TEAM, java.util.UUID.randomUUID()))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
	}
}
