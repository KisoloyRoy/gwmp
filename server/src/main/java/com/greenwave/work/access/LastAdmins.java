package com.greenwave.work.access;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

/**
 * The "last organisation admin stays" rule, in one place.
 *
 * <p>An organisation admin is an ACTIVE person P of the organisation for whom some grant g has
 * {@code g.item_id is null}, a role whose permissions contain ORG_MANAGE, and either
 * {@code g.person_id = P} or P is a member of {@code g.group_id}. Item-scoped ORG_MANAGE grants
 * and inactive people do not count.
 *
 * <p>Every entry point below, in this order: (1) takes the organisation lock
 * {@code select pg_advisory_xact_lock(hashtextextended(cast(:org as text), 0))} (run as a query,
 * result ignored; released at commit), so two removals in one organisation run one after the
 * other; (2) only then reads grants, memberships and active flags (READ COMMITTED: statements
 * after the lock see the other transaction's committed change); (3) refuses with
 * {@code CONFLICT} only if the thing being removed currently contributes an admin AND the set of
 * admins after the removal is empty. It never writes and never logs. It must run inside the
 * caller's transaction, or the lock is released at once; that is checked.
 *
 * <p>Kept separate from {@link LastAdminGuard} (which only delegates here) because PeopleTest and
 * GroupsTest replace the guard bean with a Mockito mock; if Grants and Roles injected
 * LastAdminGuard by its class those test contexts would fail to start.
 */
@Component
class LastAdmins {

	private static final String ORG_MANAGE = "ORG_MANAGE";
	private static final String LAST_ADMIN = "The last admin cannot be removed";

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
		lock(orgId);
		var holdings = holdings(orgId);
		var before = activeAdmins(orgId, holdings, null, null);
		var after = new HashSet<>(before);
		after.remove(personId); // a deactivated person is never an admin
		refuseIfLastAdminGoes(before, after, "The last admin cannot be deactivated");
	}

	/**
	 * personId leaves groupId: CONFLICT "The last admin cannot be removed". Recompute the admins
	 * as if that one membership row were gone (the person may still be admin directly or through
	 * another group, and other members of the group still count).
	 */
	void beforeRemoveMember(UUID orgId, UUID groupId, UUID personId) {
		lock(orgId);
		var holdings = holdings(orgId);
		var before = activeAdmins(orgId, holdings, null, null);
		var after = activeAdmins(orgId, holdings, groupId, personId);
		refuseIfLastAdminGoes(before, after, LAST_ADMIN);
	}

	/** grantId is deleted: CONFLICT "The last admin cannot be removed". */
	void beforeRevoke(UUID orgId, UUID grantId) {
		lock(orgId);
		var holdings = holdings(orgId);
		var before = activeAdmins(orgId, holdings, null, null);
		var rest = holdings.stream().filter(h -> !h.grantId().equals(grantId)).toList();
		refuseIfLastAdminGoes(before, activeAdmins(orgId, rest, null, null), LAST_ADMIN);
	}

	/** roleId loses ORG_MANAGE: CONFLICT "The last admin cannot be removed". */
	void beforeRoleChange(UUID orgId, UUID roleId) {
		lock(orgId);
		var holdings = holdings(orgId);
		var before = activeAdmins(orgId, holdings, null, null);
		var rest = holdings.stream().filter(h -> !h.roleId().equals(roleId)).toList();
		refuseIfLastAdminGoes(before, activeAdmins(orgId, rest, null, null), LAST_ADMIN);
	}

	/** Refuses only when the change removes at least one admin and no admin is left at all. */
	private static void refuseIfLastAdminGoes(Set<UUID> before, Set<UUID> after, String message) {
		var removed = new HashSet<>(before);
		removed.removeAll(after);
		if (!removed.isEmpty() && after.isEmpty()) {
			throw new AppException(Code.CONFLICT, message);
		}
	}

	/**
	 * The active people who are organisation admins through the given organisation-wide ORG_MANAGE
	 * holdings. When {@code leftGroup} is set, {@code leftPerson}'s membership of that group is
	 * treated as gone: they still count if they hold through another holding, and the other members
	 * of the group still count.
	 */
	private Set<UUID> activeAdmins(UUID orgId, List<Holding> holdings, UUID leftGroup, UUID leftPerson) {
		var holders = new HashSet<UUID>();
		var adminGroups = new HashSet<UUID>();
		for (var h : holdings) {
			if (h.personId() != null) {
				holders.add(h.personId());
			}
			else if (h.groupId() != null) {
				adminGroups.add(h.groupId());
			}
		}
		if (leftGroup != null && adminGroups.remove(leftGroup)) {
			var members = new HashSet<>(groups.members(orgId, List.of(leftGroup)));
			members.remove(leftPerson);
			holders.addAll(members);
		}
		holders.addAll(groups.members(orgId, adminGroups));
		return people.activeAmong(orgId, holders);
	}

	/** Every organisation-wide grant whose role carries ORG_MANAGE, as it is committed right now. */
	private List<Holding> holdings(UUID orgId) {
		return jdbc.sql("""
				select g.id, g.role_id, g.person_id, g.group_id
				  from grants g join roles r on r.id = g.role_id and r.org_id = g.org_id
				 where g.org_id = ? and g.item_id is null and cast(? as text) = any(r.permissions)
				""")
				.param(orgId).param(ORG_MANAGE)
				.query((rs, n) -> new Holding(rs.getObject("id", UUID.class), rs.getObject("role_id", UUID.class),
						rs.getObject("person_id", UUID.class), rs.getObject("group_id", UUID.class)))
				.list();
	}

	/** Serialises every last-admin check for one organisation until the caller's transaction ends. */
	private void lock(UUID orgId) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("The last-admin check must run inside a transaction");
		}
		jdbc.sql("select pg_advisory_xact_lock(hashtextextended(cast(? as text), 0))")
				.param(orgId).query().listOfRows();
	}

	private record Holding(UUID grantId, UUID roleId, UUID personId, UUID groupId) {
	}
}
