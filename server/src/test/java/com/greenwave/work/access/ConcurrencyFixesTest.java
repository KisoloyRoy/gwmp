package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.WORK_VIEW;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;

/**
 * Races on duplicate handling: two requests doing the same change at the same time must leave one
 * activity row, and a role edit must not block a grant of that role. Fixture: {@link Fixtures#access()}.
 * Both threads start together behind a barrier; every wait is bounded at 10 seconds.
 */
@Import({ Fixtures.class, AccessFixtures.class })
class ConcurrencyFixesTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired AccessFixtures ax;
	@Autowired Grants grants;
	@Autowired Roles roles;
	@Autowired People people;
	@Autowired Groups groups;

	@Test void twoConcurrentDeactivationsOfOneNonAdminWriteOneActivityRow() throws Exception {
		var f = fx.access();
		var cy = f.cy().personId();
		race(() -> people.deactivate(f.admin(), cy), () -> people.deactivate(f.admin(), cy));
		assertThat(ax.active(cy)).isFalse();
		assertThat(ax.activityCount(cy, "deactivate")).isEqualTo(1);
	}

	@Test void twoConcurrentRemovalsOfOneMemberWriteOneActivityRow() throws Exception {
		var f = fx.access();
		var cy = f.cy().personId();
		race(() -> groups.removeMember(f.admin(), f.team(), cy), () -> groups.removeMember(f.admin(), f.team(), cy));
		assertThat(ax.member(f.team(), cy)).isFalse();
		assertThat(ax.activityCount(f.team(), "remove_member")).isEqualTo(1);
	}

	@Test void aRoleEditAndAGrantOfThatRoleRunTogetherWithoutDeadlock() throws Exception {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		for (int i = 0; i < 5; i++) {
			var dee = fx.person(f.admin(), "Dee" + i, "dee" + i + "@a.test").personId();
			race(() -> roles.update(f.admin(), viewer, Set.of(WORK_VIEW)),
					() -> grants.grant(f.admin(), new NewGrant(viewer, dee, null, null)));
		}
		// the seed grant from setup plus five new organisation-wide Viewer grants
		assertThat(ax.grantCount(f.admin().orgId())).isEqualTo(6);
	}

	/** Runs both actions at the same moment and fails if either throws or takes more than 10 seconds. */
	private static void race(Runnable first, Runnable second) throws Exception {
		var pool = Executors.newFixedThreadPool(2);
		try {
			var start = new CyclicBarrier(2);
			var a = pool.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				first.run();
				return null;
			});
			var b = pool.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				second.run();
				return null;
			});
			a.get(10, TimeUnit.SECONDS);
			b.get(10, TimeUnit.SECONDS);
		}
		finally {
			pool.shutdownNow();
		}
	}
}
