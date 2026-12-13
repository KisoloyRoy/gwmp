package com.greenwave.work.access;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;

/**
 * Task 7a skeleton. The "last organisation admin stays" rule, in one place.
 *
 * <p>An organisation admin is an ACTIVE person P of the organisation for whom some grant g has
 * {@code g.item_id is null}, a role whose permissions contain ORG_MANAGE, and either
 * {@code g.person_id = P} or P is a member of {@code g.group_id}. Item-scoped ORG_MANAGE grants
 * and inactive people do not count.
 *
 * <p>Every public-to-the-package entry point below, in this order: (1) takes the organisation lock
 * {@code select pg_advisory_xact_lock(hashtextextended(cast(:org as text), 0))} (run as a query,
 * result ignored; released at commit), so two removals in one organisation run one after the
 * other; (2) only then reads grants, memberships and active flags (READ COMMITTED: statements
 * after the lock see the other transaction's committed change); (3) refuses with
 * {@code CONFLICT} only if the thing being removed currently contributes an admin AND the set of
 * admins after the removal is empty. It never writes and never logs. Must run inside the caller's
 * transaction (MANDATORY) or the lock is released at once.
 *
 * <p>Kept separate from {@link LastAdminGuard} (which only delegates here) because PeopleTest and
 * GroupsTest replace the guard bean with a Mockito mock; if Grants and Roles injected
 * LastAdminGuard by its class those test contexts would fail to start.
 */
@Component
class LastAdmins {

	private final JdbcClient jdbc;
	private final People people;
	private final Groups groups;

	LastAdmins(JdbcClient jdbc, People people, Groups groups) {
		this.jdbc = jdbc;
		this.people = people;
		this.groups = groups;
	}

	/** Deactivation of personId: CONFLICT "The last admin cannot be deactivated". */
	void beforeDeactivate(UUID orgId, UUID personId) {
		throw new UnsupportedOperationException("task 7a");
	}

	/**
	 * personId leaves groupId: CONFLICT "The last admin cannot be removed". Recompute the admins
	 * as if that one membership row were gone (the person may still be admin directly or through
	 * another group, and other members of the group still count).
	 */
	void beforeRemoveMember(UUID orgId, UUID groupId, UUID personId) {
		throw new UnsupportedOperationException("task 7a");
	}

	/** grantId is deleted: CONFLICT "The last admin cannot be removed". */
	void beforeRevoke(UUID orgId, UUID grantId) {
		throw new UnsupportedOperationException("task 7a");
	}

	/** roleId loses ORG_MANAGE: CONFLICT "The last admin cannot be removed". */
	void beforeRoleChange(UUID orgId, UUID roleId) {
		throw new UnsupportedOperationException("task 7a");
	}
}
