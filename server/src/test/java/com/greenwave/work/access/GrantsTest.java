package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.groups.Kind;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Code;
import com.greenwave.work.tree.Items;

/**
 * Task 7a: giving, taking away and listing grants. Fixture (fx.access()): organisation A, admin Ann
 * (organisation-wide Admin from setup), Cy (no grants, lead and member of "Team"), tree
 * unit > project > {task, other}.
 */
@Import({ Fixtures.class, AccessFixtures.class })
class GrantsTest extends IntegrationTest {

	private static final Set<String> GRANT_KEYS = Set.of("id", "roleId", "personId", "groupId", "itemId", "givenBy");

	@Autowired Fixtures fx;
	@Autowired AccessFixtures ax;
	@Autowired Grants grants;
	@Autowired Roles roles;
	@Autowired People people;
	@Autowired Groups groups;
	@Autowired Items items;
	@Autowired Access access;
	@Autowired TransactionTemplate tx;

	// ---- the plan's two tests, word for word ----

	@Test void managerCannotExceedTheirOwnAccess() {
		var f = fx.access();
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		var to = f.admin().personId();
		grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Contributor"), to, null, f.project()));
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Admin"), to, null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), to, null, f.unit())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> roles.update(f.cy(), fx.roleId(f.admin(), "Viewer"), Set.of(ORG_MANAGE)))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	@Test void theLastAdminStays() {
		var f = fx.access();
		var g = grants.list(f.admin(), null).getFirst();
		assertThatThrownBy(() -> grants.revoke(f.admin(), g.id())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
	}

	// ---- grant: who may give what, where ----

	@Test void grantingNeedsAccessManageOnTheItem() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantPerson(f.admin(), "Contributor", f.cy().personId(), f.project()); // holds Viewer's WORK_VIEW, but no ACCESS_MANAGE
		var grantsBefore = ax.grantCount(); var activityBefore = ax.activityCount();
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), dee.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThat(ax.grantCount()).isEqualTo(grantsBefore);
		assertThat(ax.activityCount()).isEqualTo(activityBefore);
		// with ACCESS_MANAGE there (Project Manager) the same grant goes through
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		var id = grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), dee.personId(), null, f.project()));
		assertThat(ax.grantExists(id)).isTrue();
	}

	@Test void grantingNeedsEveryPermissionOfTheRoleAtThatVeryItem() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		var finance = ax.customRole(f.admin(), "Finance", WORK_VIEW, MONEY_VIEW);
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project()); // ACCESS_MANAGE on project and below
		fx.grantPerson(f.admin(), "Finance", f.cy().personId(), f.task());            // MONEY_VIEW on task only
		// MONEY_VIEW is held at task, so Finance may be given at task
		grants.grant(f.cy(), new NewGrant(finance, dee.personId(), null, f.task()));
		// ...but not at the sibling or the parent, even though Cy holds MONEY_VIEW "somewhere"
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(finance, dee.personId(), null, f.other())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(finance, dee.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		// a role with one permission Cy lacks anywhere (Admin: ORG_MANAGE) is refused even below the project
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Admin"), dee.personId(), null, f.task())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThat(ax.grantCount(f.admin().orgId())).isEqualTo(4); // seed + PM + Finance(task, cy) + Finance(task, dee)
	}

	@Test void accessHeldAboveCoversDescendantsButNotAncestorsSiblingsOrTheOrganisation() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		var viewer = fx.roleId(f.admin(), "Viewer");
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		grants.grant(f.cy(), new NewGrant(viewer, dee.personId(), null, f.project()));
		grants.grant(f.cy(), new NewGrant(viewer, dee.personId(), null, f.task()));
		grants.grant(f.cy(), new NewGrant(viewer, dee.personId(), null, f.other()));
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(viewer, dee.personId(), null, f.unit())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(viewer, dee.personId(), null, null)))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		// a Project Manager only at task cannot give at its sibling or its parent
		var eve = fx.person(f.admin(), "Eve", "eve@a.test");
		fx.grantPerson(f.admin(), "Project Manager", eve.personId(), f.task());
		grants.grant(eve, new NewGrant(viewer, dee.personId(), null, f.task())); // idempotent: already exists
		assertThatThrownBy(() -> grants.grant(eve, new NewGrant(viewer, f.cy().personId(), null, f.other())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.grant(eve, new NewGrant(viewer, f.cy().personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	@Test void anItemScopedAdminCannotGiveOrganisationWideGrants() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantPerson(f.admin(), "Admin", f.cy().personId(), f.unit()); // Admin of the whole tree, not of the organisation
		grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Admin"), dee.personId(), null, f.project()));
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), dee.personId(), null, null)))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Admin"), dee.personId(), null, null)))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	@Test void ownershipDoesNotCountAsHoldingWhenGiving() {
		// The owner rule gives WORK_VIEW/WORK_EDIT on the owned item only; a grant there would flow down
		// to its children, so counting ownership would let the owner give more than they hold.
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		var delegate = ax.customRole(f.admin(), "Delegate", WORK_VIEW, ACCESS_MANAGE);
		var editor = ax.customRole(f.admin(), "Editor", WORK_VIEW, WORK_EDIT);
		fx.grantPerson(f.admin(), "Delegate", f.cy().personId(), f.project());
		items.create(f.admin(), "Child", f.project(), null); // an Editor grant at project would reach this child
		jdbcOwn(f.project(), f.cy().personId());
		assertThat(access.can(f.cy(), WORK_EDIT, f.project())).isTrue(); // by ownership
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(editor, dee.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
		grants.grant(f.cy(), new NewGrant(delegate, dee.personId(), null, f.project())); // holds both via the grant
	}

	// ---- grant: input shape, organisation boundary and the 404-before-403 rule ----

	@Test void grantNeedsARoleAndExactlyOneOfPersonOrGroup() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		var before = ax.grantCount();
		for (var bad : new NewGrant[] {
				new NewGrant(viewer, null, null, f.project()),
				new NewGrant(viewer, f.cy().personId(), f.team(), f.project()),
				new NewGrant(null, f.cy().personId(), null, f.project()),
				// shape is checked before anything is looked up: a foreign/unknown item does not turn it into 404
				new NewGrant(viewer, f.cy().personId(), f.team(), UUID.randomUUID()) }) {
			assertThatThrownBy(() -> grants.grant(f.admin(), bad)).as(bad.toString())
					.extracting("code").isEqualTo(Code.INVALID);
			assertThatThrownBy(() -> grants.grant(f.cy(), bad)).as("no rights, " + bad)
					.extracting("code").isEqualTo(Code.INVALID);
		}
		assertThatThrownBy(() -> grants.grant(f.admin(), null)).extracting("code").isEqualTo(Code.INVALID);
		assertThat(ax.grantCount()).isEqualTo(before);
	}

	@Test void grantToAnInactivePersonIsInvalid() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		ax.deactivateDirectly(dee.personId());
		var before = ax.grantCount();
		assertThatThrownBy(() -> grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Viewer"), dee.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.INVALID);
		assertThat(ax.grantCount()).isEqualTo(before);
	}

	@Test void aRolePersonGroupOrItemOfAnotherOrganisationIsNotFoundAndNothingIsInserted() {
		var f = fx.access(); var b = fx.org("B");
		var bItem = items.create(b, "B unit", null, null);
		var bGroup = groups.create(b, "B team", Kind.CUSTOM, null);
		var bViewer = fx.roleId(b, "Viewer");
		var aViewer = fx.roleId(f.admin(), "Viewer");
		var grantsBefore = ax.grantCount(); var activityBefore = ax.activityCount();
		// A's admin (who holds everything in A) sends B's ids: there are no composite FKs, so only the service stops these
		for (var bad : new NewGrant[] {
				new NewGrant(bViewer, f.cy().personId(), null, f.project()),
				new NewGrant(bViewer, f.cy().personId(), null, null),
				new NewGrant(aViewer, b.personId(), null, f.project()),
				new NewGrant(aViewer, b.personId(), null, null),
				new NewGrant(aViewer, null, bGroup, f.project()),
				new NewGrant(aViewer, f.cy().personId(), null, bItem),
				new NewGrant(UUID.randomUUID(), f.cy().personId(), null, f.project()),
				new NewGrant(aViewer, UUID.randomUUID(), null, f.project()),
				new NewGrant(aViewer, null, UUID.randomUUID(), f.project()),
				new NewGrant(aViewer, f.cy().personId(), null, UUID.randomUUID()) }) {
			assertThatThrownBy(() -> grants.grant(f.admin(), bad)).as(bad.toString())
					.extracting("code").isEqualTo(Code.NOT_FOUND);
		}
		assertThat(ax.grantCount()).isEqualTo(grantsBefore);
		assertThat(ax.activityCount()).isEqualTo(activityBefore);
	}

	@Test void aForeignItemIsNotFoundEvenForSomeoneWithNoRightsNotForbidden() {
		var f = fx.access(); var b = fx.org("B");
		var bItem = items.create(b, "B unit", null, null);
		var viewer = fx.roleId(f.admin(), "Viewer");
		// Cy holds nothing at all; the ordering rule still answers 404 for ids outside the organisation
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(viewer, f.cy().personId(), null, bItem)))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(b, "Viewer"), f.cy().personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(viewer, b.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		// and B's admin, who is admin of B, cannot reach A's item
		assertThatThrownBy(() -> grants.grant(b, new NewGrant(fx.roleId(b, "Viewer"), b.personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
		// same item inside A, same actor: now it is FORBIDDEN, proving the 404 above was about the organisation
		assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(viewer, f.cy().personId(), null, f.project())))
				.extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	// ---- grant: idempotence and logging ----

	@Test void anIdenticalGrantReturnsTheExistingIdAndWritesNothing() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		var first = grants.grant(f.admin(), new NewGrant(viewer, f.cy().personId(), null, f.project()));
		var activity = ax.activityCount(); var count = ax.grantCount();
		assertThat(grants.grant(f.admin(), new NewGrant(viewer, f.cy().personId(), null, f.project()))).isEqualTo(first);
		// organisation-wide (item null) duplicates are found too: the unique key treats nulls as equal
		var orgWide = grants.grant(f.admin(), new NewGrant(viewer, null, f.team(), null));
		assertThat(grants.grant(f.admin(), new NewGrant(viewer, null, f.team(), null))).isEqualTo(orgWide);
		// giving Ann the Admin role she already has from setup returns the setup grant
		assertThat(grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Admin"), f.admin().personId(), null, null)))
				.isEqualTo(ax.seedGrant(f.admin()));
		assertThat(ax.grantCount()).isEqualTo(count + 1);
		assertThat(ax.activityCount()).isEqualTo(activity + 1);
	}

	@Test void aGrantIsLoggedOnceWithTheContractShapeInTheSameTransaction() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		var activity = ax.activityCount();
		var id = grants.grant(f.admin(), new NewGrant(viewer, f.cy().personId(), null, f.project()));
		assertThat(ax.activityCount()).isEqualTo(activity + 1);
		assertThat(ax.activityCount(id, "create")).isEqualTo(1);
		assertThat(ax.activityActor(id, "create")).isEqualTo(f.admin().personId());
		assertThat(ax.isNull(id, "create", "before")).isTrue();
		assertThat(ax.keys(id, "create", "after")).isEqualTo(GRANT_KEYS);
		assertThat(ax.field(id, "create", "after", "id")).isEqualTo(id.toString());
		assertThat(ax.field(id, "create", "after", "roleId")).isEqualTo(viewer.toString());
		assertThat(ax.field(id, "create", "after", "personId")).isEqualTo(f.cy().personId().toString());
		assertThat(ax.field(id, "create", "after", "groupId")).isNull();
		assertThat(ax.field(id, "create", "after", "itemId")).isEqualTo(f.project().toString());
		assertThat(ax.field(id, "create", "after", "givenBy")).isEqualTo(f.admin().personId().toString());
		// a group grant: personId is the null key
		var gid = grants.grant(f.admin(), new NewGrant(viewer, null, f.team(), null));
		assertThat(ax.keys(gid, "create", "after")).isEqualTo(GRANT_KEYS);
		assertThat(ax.field(gid, "create", "after", "personId")).isNull();
		assertThat(ax.field(gid, "create", "after", "groupId")).isEqualTo(f.team().toString());
		assertThat(ax.field(gid, "create", "after", "itemId")).isNull();
		// rolled back together: the grant and its activity row live in one transaction
		var grantsBefore = ax.grantCount(); var activityBefore = ax.activityCount();
		tx.executeWithoutResult(s -> {
			grants.grant(f.admin(), new NewGrant(viewer, f.cy().personId(), null, f.task()));
			s.setRollbackOnly();
		});
		assertThat(ax.grantCount()).isEqualTo(grantsBefore);
		assertThat(ax.activityCount()).isEqualTo(activityBefore);
	}

	@Test void theSetupGrantIsLoggedWithTheSameShapeAsEveryOtherGrant() {
		var a = fx.org("A");
		var seed = ax.seedGrant(a);
		assertThat(ax.keys(seed, "create", "after")).isEqualTo(GRANT_KEYS);
		assertThat(ax.field(seed, "create", "after", "groupId")).isNull();
		assertThat(ax.field(seed, "create", "after", "itemId")).isNull();
		assertThat(ax.field(seed, "create", "after", "givenBy")).isEqualTo(a.personId().toString());
	}

	@Test void seedFirstAdminRefusesAnOrganisationThatAlreadyHasGrants() {
		var f = fx.access();
		var before = ax.grantCount();
		assertThatThrownBy(() -> grants.seedFirstAdmin(f.admin().orgId(), fx.roleId(f.admin(), "Admin"), f.cy().personId()))
				.extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.grantCount()).isEqualTo(before);
		assertThat(access.can(f.cy(), ORG_MANAGE, null)).isFalse();
	}

	// ---- revoke ----

	@Test void revokingNeedsAccessManageAndEveryPermissionOfTheRoleAtTheGrantsItem() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		var viewerAtTask = fx.grantPerson(f.admin(), "Viewer", dee.personId(), f.task());
		var viewerAtUnit = fx.grantPerson(f.admin(), "Viewer", dee.personId(), f.unit());
		var adminAtTask = fx.grantPerson(f.admin(), "Admin", dee.personId(), f.task());
		var activity = ax.activityCount();
		assertThatThrownBy(() -> grants.revoke(f.cy(), viewerAtUnit)).extracting("code").isEqualTo(Code.FORBIDDEN); // above Cy
		assertThatThrownBy(() -> grants.revoke(f.cy(), adminAtTask)).extracting("code").isEqualTo(Code.FORBIDDEN);  // role exceeds Cy
		assertThat(ax.grantExists(viewerAtUnit)).isTrue();
		assertThat(ax.grantExists(adminAtTask)).isTrue();
		assertThat(ax.activityCount()).isEqualTo(activity);
		grants.revoke(f.cy(), viewerAtTask); // inherited ACCESS_MANAGE + WORK_VIEW at task
		assertThat(ax.grantExists(viewerAtTask)).isFalse();
		// someone with WORK_VIEW but no ACCESS_MANAGE cannot revoke even a Viewer grant
		var eve = fx.person(f.admin(), "Eve", "eve@a.test");
		fx.grantPerson(f.admin(), "Contributor", eve.personId(), f.project());
		var viewerAtOther = fx.grantPerson(f.admin(), "Viewer", dee.personId(), f.other());
		assertThatThrownBy(() -> grants.revoke(eve, viewerAtOther)).extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	@Test void revokingSomeoneElsesGrantOfARoleYouOnlyPartlyHoldIsForbidden() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		ax.customRole(f.admin(), "Finance", WORK_VIEW, MONEY_VIEW);
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project()); // has WORK_VIEW, not MONEY_VIEW
		var finance = grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Finance"), dee.personId(), null, f.task()));
		assertThatThrownBy(() -> grants.revoke(f.cy(), finance)).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThat(ax.grantExists(finance)).isTrue();
		assertThat(ax.activityCount(finance, "revoke")).isZero();
	}

	@Test void revokingAGrantOfAnotherOrganisationOrAnUnknownOrRemovedGrantIsNotFound() {
		var f = fx.access(); var b = fx.org("B");
		var bSeed = ax.seedGrant(b);
		assertThatThrownBy(() -> grants.revoke(f.admin(), bSeed)).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> grants.revoke(f.cy(), bSeed)).extracting("code").isEqualTo(Code.NOT_FOUND); // 404, not 403
		assertThatThrownBy(() -> grants.revoke(f.admin(), UUID.randomUUID())).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThat(ax.grantExists(bSeed)).isTrue();
		var g = fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), f.project());
		grants.revoke(f.admin(), g);
		assertThatThrownBy(() -> grants.revoke(f.admin(), g)).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThat(ax.activityCount(g, "revoke")).isEqualTo(1);
	}

	@Test void aRevocationIsLoggedOnceWithTheGrantAsBefore() {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		var g = grants.grant(f.admin(), new NewGrant(viewer, null, f.team(), f.project()));
		var activity = ax.activityCount();
		grants.revoke(f.admin(), g);
		assertThat(ax.grantExists(g)).isFalse();
		assertThat(ax.activityCount()).isEqualTo(activity + 1);
		assertThat(ax.activityCount(g, "revoke")).isEqualTo(1);
		assertThat(ax.activityActor(g, "revoke")).isEqualTo(f.admin().personId());
		assertThat(ax.isNull(g, "revoke", "after")).isTrue();
		assertThat(ax.keys(g, "revoke", "before")).isEqualTo(GRANT_KEYS);
		assertThat(ax.field(g, "revoke", "before", "id")).isEqualTo(g.toString());
		assertThat(ax.field(g, "revoke", "before", "roleId")).isEqualTo(viewer.toString());
		assertThat(ax.field(g, "revoke", "before", "groupId")).isEqualTo(f.team().toString());
		assertThat(ax.field(g, "revoke", "before", "personId")).isNull();
		assertThat(ax.field(g, "revoke", "before", "itemId")).isEqualTo(f.project().toString());
		assertThat(ax.field(g, "revoke", "before", "givenBy")).isEqualTo(f.admin().personId().toString());
		assertThat(access.can(f.cy(), WORK_VIEW, f.project())).isFalse();
	}

	// ---- list ----

	@Test void listShowsWhoRoleAndGiverOfTheGrantsMadeAtExactlyThatItem() {
		var f = fx.access(); var dee = fx.person(f.admin(), "Dee", "dee@a.test");
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.unit());
		var c = grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Contributor"), dee.personId(), null, f.project()));
		var t = grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), null, f.team(), f.project()));
		grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Viewer"), dee.personId(), null, f.task())); // not at project
		assertThat(grants.list(f.admin(), f.project())).containsExactly(
				new GrantView(c, "Dee", "Contributor", "Ann"),
				new GrantView(t, "Team", "Viewer", "Cy"));
		assertThat(grants.list(f.admin(), null)).containsExactly(
				new GrantView(ax.seedGrant(f.admin()), "Ann", "Admin", "Ann"));
		// Cy manages access from unit down, so may list there, but not organisation-wide
		assertThat(grants.list(f.cy(), f.project())).hasSize(2);
		assertThatThrownBy(() -> grants.list(f.cy(), null)).extracting("code").isEqualTo(Code.FORBIDDEN);
		assertThatThrownBy(() -> grants.list(dee, f.project())).extracting("code").isEqualTo(Code.FORBIDDEN);
	}

	@Test void listStaysInsideTheOrganisation() {
		var f = fx.access(); var b = fx.org("B");
		assertThat(grants.list(b, null)).containsExactly(new GrantView(ax.seedGrant(b), "Ann", "Admin", "Ann"));
		assertThat(grants.list(b, null)).extracting(GrantView::id).doesNotContain(ax.seedGrant(f.admin()));
		assertThatThrownBy(() -> grants.list(b, f.project())).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThatThrownBy(() -> grants.list(f.cy(), UUID.randomUUID())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void aGroupGrantReachesTheGroupsMembers() {
		var f = fx.access();
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isFalse();
		grants.grant(f.admin(), new NewGrant(fx.roleId(f.admin(), "Contributor"), null, f.team(), f.project()));
		assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue();
	}

	private void jdbcOwn(UUID item, UUID person) {
		ax.jdbc.sql("update work_items set owner_id = ? where id = ?").params(person, item).update();
	}
}
