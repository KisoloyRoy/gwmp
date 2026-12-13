package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

/**
 * Task 7a: the last organisation admin stays (Review Focus 3). An organisation admin is an ACTIVE
 * person holding ORG_MANAGE through an organisation-wide grant, directly or through a group.
 */
@Import({ Fixtures.class, AccessFixtures.class })
class LastAdminGuardTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired AccessFixtures ax;
	@Autowired Grants grants;
	@Autowired People people;
	@Autowired Groups groups;
	@Autowired Access access;
	@Autowired TransactionTemplate tx;

	private final ExecutorService pool = Executors.newFixedThreadPool(2);

	@AfterEach void stopPool() {
		pool.shutdownNow();
	}

	@Test void theOnlyAdminCannotBeDeactivatedButOthersCan() {
		var f = fx.access();
		fx.org("B"); // another organisation's admin never counts for A
		var activity = ax.activityCount();
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.active(f.admin().personId())).isTrue();
		assertThat(ax.activityCount()).isEqualTo(activity);
		people.deactivate(f.admin(), f.cy().personId()); // not an admin: no objection
		assertThat(ax.active(f.cy().personId())).isFalse();
	}

	@Test void withTwoAdminsOneMayGoButNotTheSecond() {
		var f = fx.access(); var bo = fx.person(f.admin(), "Bo", "bo@a.test");
		var boGrant = fx.grantPerson(f.admin(), "Admin", bo.personId(), null);
		// revoke: the first goes, the second is refused
		grants.revoke(f.admin(), boGrant);
		assertThat(ax.activityCount(boGrant, "revoke")).isEqualTo(1);
		var seed = ax.seedGrant(f.admin());
		assertThatThrownBy(() -> grants.revoke(f.admin(), seed)).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.grantExists(seed)).isTrue();
		assertThat(ax.activityCount(seed, "revoke")).isZero();
		// deactivate: same, with a fresh second admin
		var cyGrant = fx.grantPerson(f.admin(), "Admin", f.cy().personId(), null);
		people.deactivate(f.admin(), f.cy().personId());
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.grantExists(cyGrant)).isTrue();
	}

	@Test void aDeactivatedAdminDoesNotCount() {
		var f = fx.access(); var bo = fx.person(f.admin(), "Bo", "bo@a.test");
		var boGrant = fx.grantPerson(f.admin(), "Admin", bo.personId(), null);
		ax.deactivateDirectly(bo.personId());
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThatThrownBy(() -> grants.revoke(f.admin(), ax.seedGrant(f.admin()))).extracting("code").isEqualTo(Code.CONFLICT);
		// the inactive admin's own grant contributes no admin, so it may be revoked
		grants.revoke(f.admin(), boGrant);
		assertThat(ax.grantExists(boGrant)).isFalse();
	}

	@Test void anItemScopedAdminGrantDoesNotCount() {
		var f = fx.access();
		var cyAdminAtUnit = fx.grantPerson(f.admin(), "Admin", f.cy().personId(), f.unit());
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThatThrownBy(() -> grants.revoke(f.admin(), ax.seedGrant(f.admin()))).extracting("code").isEqualTo(Code.CONFLICT);
		// and revoking an item-scoped Admin grant is never a last-admin question
		grants.revoke(f.admin(), cyAdminAtUnit);
		assertThat(ax.grantExists(cyAdminAtUnit)).isFalse();
	}

	@Test void revokingAGrantThatGivesNoAdminIsNeverRefused() {
		var f = fx.access();
		var viewerOrgWide = fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), null);
		var teamViewer = fx.grantGroup(f.admin(), "Viewer", f.team(), null);
		grants.revoke(f.admin(), viewerOrgWide);
		grants.revoke(f.admin(), teamViewer);
		assertThat(ax.grantExists(viewerOrgWide)).isFalse();
		assertThat(ax.grantExists(teamViewer)).isFalse();
		assertThatThrownBy(() -> grants.revoke(f.admin(), ax.seedGrant(f.admin()))).extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void anyRoleWithOrgManageCountsNotJustTheOneCalledAdmin() {
		var f = fx.access();
		ax.customRole(f.admin(), "Org Admin", ORG_MANAGE);
		var cyOrgAdmin = fx.grantPerson(f.admin(), "Org Admin", f.cy().personId(), null);
		grants.revoke(f.admin(), ax.seedGrant(f.admin())); // Cy remains an organisation admin
		assertThat(access.can(f.cy(), ORG_MANAGE, null)).isTrue();
		assertThatThrownBy(() -> people.deactivate(f.cy(), f.cy().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.grantExists(cyOrgAdmin)).isTrue();
	}

	@Test void anAdminThroughAGroupCountsAndTheLastOneCannotLeaveTheGroup() {
		var f = fx.access(); // Cy is the only member of Team
		var teamAdmin = fx.grantGroup(f.admin(), "Admin", f.team(), null);
		grants.revoke(f.admin(), ax.seedGrant(f.admin())); // fine: Cy is admin through Team
		var activity = ax.activityCount();
		assertThatThrownBy(() -> groups.removeMember(f.cy(), f.team(), f.cy().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.member(f.team(), f.cy().personId())).isTrue();
		assertThatThrownBy(() -> people.deactivate(f.cy(), f.cy().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThatThrownBy(() -> grants.revoke(f.cy(), teamAdmin)).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.activityCount()).isEqualTo(activity);
		// with Ann in the team too, Cy may leave; then Ann is the last and may not
		groups.addMember(f.cy(), f.team(), f.admin().personId());
		groups.removeMember(f.cy(), f.team(), f.cy().personId());
		assertThat(ax.member(f.team(), f.cy().personId())).isFalse();
		assertThatThrownBy(() -> groups.removeMember(f.admin(), f.team(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.member(f.team(), f.admin().personId())).isTrue();
	}

	@Test void leavingAnAdminGroupIsFineWhileTheSamePersonIsStillAdminDirectly() {
		var f = fx.access();
		fx.grantGroup(f.admin(), "Admin", f.team(), null);
		groups.addMember(f.admin(), f.team(), f.admin().personId());
		ax.deactivateDirectly(f.cy().personId()); // Ann is now the only active admin, directly AND through Team
		groups.removeMember(f.admin(), f.team(), f.admin().personId()); // her direct grant remains
		assertThat(ax.member(f.team(), f.admin().personId())).isFalse();
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void leavingAGroupThatGivesNoAdminIsNeverRefused() {
		var f = fx.access();
		fx.grantGroup(f.admin(), "Admin", f.team(), f.unit()); // item-scoped: not an admin source
		groups.addMember(f.admin(), f.team(), f.admin().personId());
		groups.removeMember(f.admin(), f.team(), f.admin().personId());
		assertThat(ax.member(f.team(), f.admin().personId())).isFalse();
		assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
	}

	// ---- concurrency: the check and the change must be serialised per organisation ----

	/**
	 * Ann and Bo are the two admins. T1 deactivates Bo and keeps its transaction open; T2 then tries
	 * to deactivate Ann. Without a per-organisation lock taken before the admins are counted, T2
	 * still sees Bo active (T1 has not committed), both commit, and nobody is admin. With the lock,
	 * T2 waits for T1, then sees Bo inactive and is refused.
	 */
	@Test void twoConcurrentDeactivationsOfTheLastTwoAdminsCannotBothSucceed() throws Exception {
		var f = fx.access(); var bo = fx.person(f.admin(), "Bo", "bo@a.test");
		fx.grantPerson(f.admin(), "Admin", bo.personId(), null);
		var t1Changed = new CountDownLatch(1);
		var t2Done = new CountDownLatch(1);
		var t2FinishedWhileT1WasOpen = new AtomicBoolean();
		var t1 = pool.submit(() -> tx.executeWithoutResult(s -> {
			people.deactivate(f.admin(), bo.personId());
			t1Changed.countDown();
			t2FinishedWhileT1WasOpen.set(await(t2Done, 1500));
		}));
		var t2 = pool.submit(() -> {
			try {
				if (!await(t1Changed, 20_000)) {
					return (Throwable) new AssertionError("T1 never deactivated Bo");
				}
				people.deactivate(bo, f.admin().personId());
				return null;
			}
			catch (Throwable e) {
				return e;
			}
			finally {
				t2Done.countDown();
			}
		});
		t1.get(30, TimeUnit.SECONDS);
		var t2Error = t2.get(30, TimeUnit.SECONDS);
		assertThat(t2FinishedWhileT1WasOpen).as("T2 must wait for T1's lock").isFalse();
		assertThat(t2Error).isInstanceOf(AppException.class).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.active(bo.personId())).isFalse();
		assertThat(ax.active(f.admin().personId())).isTrue();
	}

	/** The same race through two revocations of the last two organisation-wide Admin grants. */
	@Test void twoConcurrentRevocationsOfTheLastTwoAdminGrantsCannotBothSucceed() throws Exception {
		var f = fx.access(); var bo = fx.person(f.admin(), "Bo", "bo@a.test");
		var boGrant = fx.grantPerson(f.admin(), "Admin", bo.personId(), null);
		var annGrant = ax.seedGrant(f.admin());
		var t1Changed = new CountDownLatch(1);
		var t2Done = new CountDownLatch(1);
		var t2FinishedWhileT1WasOpen = new AtomicBoolean();
		var t1 = pool.submit(() -> tx.executeWithoutResult(s -> {
			grants.revoke(f.admin(), boGrant);
			t1Changed.countDown();
			t2FinishedWhileT1WasOpen.set(await(t2Done, 1500));
		}));
		var t2 = pool.submit(() -> {
			try {
				if (!await(t1Changed, 20_000)) {
					return (Throwable) new AssertionError("T1 never revoked Bo's grant");
				}
				grants.revoke(f.admin(), annGrant);
				return null;
			}
			catch (Throwable e) {
				return e;
			}
			finally {
				t2Done.countDown();
			}
		});
		t1.get(30, TimeUnit.SECONDS);
		var t2Error = t2.get(30, TimeUnit.SECONDS);
		assertThat(t2FinishedWhileT1WasOpen).as("T2 must wait for T1's lock").isFalse();
		// exactly one succeeded: T1 committed; T2 was refused (CONFLICT from the guard)
		assertThat(t2Error).isInstanceOf(AppException.class).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(ax.grantExists(boGrant)).isFalse();
		assertThat(ax.grantExists(annGrant)).isTrue();
		assertThat(access.can(f.admin(), ORG_MANAGE, null)).isTrue();
	}

	private static boolean await(CountDownLatch latch, long millis) {
		try {
			return latch.await(millis, TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}
}
