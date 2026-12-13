package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.shared.Code;

/** Task 7a: listing and editing roles (Review Focus 4: only organisation-wide ORG_MANAGE edits roles). */
@Import({ Fixtures.class, AccessFixtures.class })
class RolesTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired AccessFixtures ax;
	@Autowired Roles roles;
	@Autowired Access access;

	@Test void onlyOrganisationWideOrgManageMayEditRoles() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		var activity = ax.activityCount();
		// nothing at all
		assertThatThrownBy(() -> roles.update(f.cy(), viewer, Set.of(WORK_VIEW, WORK_EDIT))).extracting("code").isEqualTo(Code.FORBIDDEN);
		// organisation-wide access management is not organisation management
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), null);
		assertThatThrownBy(() -> roles.update(f.cy(), viewer, Set.of(WORK_VIEW, WORK_EDIT))).extracting("code").isEqualTo(Code.FORBIDDEN);
		// Admin over the whole tree is still not admin of the organisation (ORG-level checks pass item null)
		fx.grantPerson(f.admin(), "Admin", f.cy().personId(), f.unit());
		assertThatThrownBy(() -> roles.update(f.cy(), viewer, Set.of(WORK_VIEW, WORK_EDIT))).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThat(ax.permissions(viewer)).containsExactly(WORK_VIEW);
		assertThat(ax.activityCount()).isEqualTo(activity);
		// the organisation admin may
		roles.update(f.admin(), viewer, Set.of(WORK_VIEW, WORK_EDIT));
		assertThat(ax.permissions(viewer)).containsExactlyInAnyOrder(WORK_VIEW, WORK_EDIT);
	}

	@Test void aNonAdminLearnsNothingAboutRoleIdsButAnAdminGetsNotFoundForForeignOnes() {
		var f = fx.access(); var b = fx.org("B");
		var bViewer = fx.roleId(b, "Viewer");
		// ordering rule step 2: the organisation-level permission is checked before ids are resolved
		assertThatThrownBy(() -> roles.update(f.cy(), bViewer, Set.of(WORK_VIEW))).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> roles.update(f.cy(), UUID.randomUUID(), Set.of(WORK_VIEW))).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> roles.update(f.admin(), bViewer, Set.of(WORK_VIEW, WORK_EDIT))).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> roles.update(f.admin(), UUID.randomUUID(), Set.of(WORK_VIEW))).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThat(ax.permissions(bViewer)).containsExactly(WORK_VIEW);
	}

	@Test void anEmptyOrMissingPermissionSetIsInvalidBeforeAnythingElse() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		assertThatThrownBy(() -> roles.update(f.admin(), viewer, Set.of())).extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> roles.update(f.admin(), viewer, null)).extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> roles.update(f.cy(), viewer, Set.of())).extracting("code").isEqualTo(Code.INVALID);
		var withNull = new HashSet<Permission>(); withNull.add(WORK_VIEW); withNull.add(null);
		assertThatThrownBy(() -> roles.update(f.admin(), viewer, withNull)).extracting("code").isEqualTo(Code.INVALID);
		assertThat(ax.permissions(viewer)).containsExactly(WORK_VIEW);
	}

	@Test void theEditorMustHoldEveryPermissionTheyAddButNotThoseKeptOrRemoved() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		var orgAdmin = ax.customRole(f.admin(), "Org Admin", ORG_MANAGE, WORK_VIEW);
		fx.grantPerson(f.admin(), "Org Admin", dee.personId(), null); // organisation manager without MONEY_VIEW
		var viewer = fx.roleId(f.admin(), "Viewer");
		var contributor = fx.roleId(f.admin(), "Contributor");
		var activity = ax.activityCount();
		assertThatThrownBy(() -> roles.update(dee, viewer, Set.of(WORK_VIEW, MONEY_VIEW))).extracting("code").isEqualTo(Code.FORBIDDEN);
		// nor can she raise her own role to get what she lacks
		assertThatThrownBy(() -> roles.update(dee, orgAdmin, Set.of(ORG_MANAGE, WORK_VIEW, MONEY_VIEW))).extracting("code").isEqualTo(Code.FORBIDDEN);
		// holding MONEY_VIEW only on an item does not count: role edits are organisation-wide
		ax.customRole(f.admin(), "Money", MONEY_VIEW);
		fx.grantPerson(f.admin(), "Money", dee.personId(), f.unit());
		assertThatThrownBy(() -> roles.update(dee, viewer, Set.of(WORK_VIEW, MONEY_VIEW))).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThat(ax.permissions(viewer)).containsExactly(WORK_VIEW);
		assertThat(ax.permissions(orgAdmin)).containsExactlyInAnyOrder(ORG_MANAGE, WORK_VIEW);
		assertThat(ax.activityCount()).isEqualTo(activity);
		// adding what she holds is fine
		roles.update(dee, viewer, Set.of(WORK_VIEW, ORG_MANAGE));
		assertThat(ax.permissions(viewer)).containsExactlyInAnyOrder(WORK_VIEW, ORG_MANAGE);
		// removing permissions she does not hold, or keeping them, is fine
		roles.update(dee, contributor, Set.of(WORK_VIEW, WORK_CREATE));
		assertThat(ax.permissions(contributor)).containsExactlyInAnyOrder(WORK_VIEW, WORK_CREATE);
		var pm = fx.roleId(f.admin(), "Project Manager");
		roles.update(dee, pm, EnumSet.of(WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, ACCESS_MANAGE, ORG_MANAGE));
		assertThat(ax.permissions(pm)).contains(ACCESS_MANAGE, REPORT_APPROVE, ORG_MANAGE);
	}

	@Test void anUpdateReturnsTheRoleIsLoggedOnceAndReachesExistingHolders() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), f.project());
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isFalse();
		var activity = ax.activityCount();
		var view = roles.update(f.admin(), viewer, Set.of(WORK_VIEW, WORK_EDIT));
		assertThat(view).isEqualTo(new RoleView(viewer, "Viewer", EnumSet.of(WORK_VIEW, WORK_EDIT)));
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue(); // the edit applies to the existing grant
		assertThat(ax.activityCount()).isEqualTo(activity + 1);
		assertThat(ax.activityCount(viewer, "update")).isEqualTo(1);
		assertThat(ax.activityActor(viewer, "update")).isEqualTo(f.admin().personId());
		assertThat(ax.keys(viewer, "update", "before")).isEqualTo(Set.of("id", "name", "permissions"));
		assertThat(ax.keys(viewer, "update", "after")).isEqualTo(Set.of("id", "name", "permissions"));
		assertThat(ax.field(viewer, "update", "after", "name")).isEqualTo("Viewer");
		assertThat(ax.array(viewer, "update", "before", "permissions")).containsExactly("WORK_VIEW");
		assertThat(ax.array(viewer, "update", "after", "permissions")).containsExactlyInAnyOrder("WORK_VIEW", "WORK_EDIT");
	}

	@Test void droppingOrgManageFromTheOnlyAdminRoleIsRefused() {
		var f = fx.access();
		var admin = fx.roleId(f.admin(), "Admin");
		var withoutOrgManage = EnumSet.complementOf(EnumSet.of(ORG_MANAGE));
		assertThatThrownBy(() -> roles.update(f.admin(), admin, withoutOrgManage)).extracting("code").isEqualTo(Code.CONFLICT);
		// a second person holding the SAME role does not help: both would lose it
		var bo = fx.person(f.admin(), "Bo", "bo@a.test");
		fx.grantPerson(f.admin(), "Admin", bo.personId(), null);
		assertThatThrownBy(() -> roles.update(f.admin(), admin, withoutOrgManage)).extracting("code").isEqualTo(Code.CONFLICT);
		// an item-scoped holder of another ORG_MANAGE role does not count
		var orgAdmin = ax.customRole(f.admin(), "Org Admin", ORG_MANAGE, WORK_VIEW);
		var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantPerson(f.admin(), "Org Admin", dee.personId(), f.unit());
		assertThatThrownBy(() -> roles.update(f.admin(), admin, withoutOrgManage)).extracting("code").isEqualTo(Code.CONFLICT);
		// an inactive organisation-wide holder of it does not count either
		fx.grantPerson(f.admin(), "Org Admin", dee.personId(), null);
		ax.deactivateDirectly(dee.personId());
		assertThatThrownBy(() -> roles.update(f.admin(), admin, withoutOrgManage)).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.permissions(admin)).contains(ORG_MANAGE);
		assertThat(ax.activityCount(admin, "update")).isZero(); // refusals write nothing
		// an ACTIVE organisation-wide admin through a different role makes it allowed
		var eve = fx.person(f.admin(), "Eve", "eve@a.test");
		fx.grantPerson(f.admin(), "Org Admin", eve.personId(), null);
		roles.update(f.admin(), admin, withoutOrgManage);
		assertThat(ax.permissions(admin)).doesNotContain(ORG_MANAGE);
		// and now Org Admin is the only admin-bearing role: it keeps ORG_MANAGE (nothing is added, so only the guard speaks)
		assertThatThrownBy(() -> roles.update(eve, orgAdmin, Set.of(WORK_VIEW))).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.permissions(orgAdmin)).containsExactlyInAnyOrder(ORG_MANAGE, WORK_VIEW);
		assertThat(ax.activityCount(orgAdmin, "update")).isZero();
		assertThat(ax.activityCount(admin, "update")).isEqualTo(1);
	}

	@Test void anAdminRoleHeldOnlyThroughAGroupStillCounts() {
		var f = fx.access();
		var orgAdmin = ax.customRole(f.admin(), "Org Admin", ORG_MANAGE, WORK_VIEW);
		fx.grantGroup(f.admin(), "Org Admin", f.team(), null); // Cy is a member of the team
		var admin = fx.roleId(f.admin(), "Admin");
		roles.update(f.admin(), admin, EnumSet.complementOf(EnumSet.of(ORG_MANAGE)));
		assertThatThrownBy(() -> roles.update(f.cy(), orgAdmin, Set.of(WORK_VIEW))).extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void anySignedInPersonListsTheirOwnOrganisationsRolesByName() {
		var f = fx.access(); var b = fx.org("B");
		roles.update(b, fx.roleId(b, "Viewer"), Set.of(WORK_VIEW, WORK_CREATE));
		var list = roles.list(f.cy()); // Cy holds no grant at all
		assertThat(list).extracting(RoleView::name)
				.containsExactly("Admin", "Contributor", "Project Manager", "Team Lead", "Viewer");
		assertThat(list).extracting(RoleView::id).doesNotContain(fx.roleId(b, "Viewer"));
		assertThat(list.getLast()).isEqualTo(new RoleView(fx.roleId(f.admin(), "Viewer"), "Viewer", Set.of(WORK_VIEW)));
		assertThat(list.getFirst().permissions()).isEqualTo(EnumSet.allOf(Permission.class));
	}
}
