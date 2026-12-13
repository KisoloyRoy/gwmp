package com.greenwave.work.access;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.tree.Items;

/**
 * Who holds which role where. Grants enforce their own rules (callers do not pre-check): nobody
 * gives or takes away more than they hold, and the last organisation admin stays.
 *
 * <p>Task 7a skeleton: every method marked "task 7a" must be implemented to the contract in its
 * Javadoc; see docs/architecture/task-7a-implementation-notes.md.
 */
@Service
public class Grants {

	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final Access access;
	private final Items items;
	private final People people;
	private final Groups groups;
	private final LastAdmins lastAdmins;

	Grants(JdbcClient jdbc, ActivityLog log, Access access, Items items, People people, Groups groups,
			LastAdmins lastAdmins) {
		this.jdbc = jdbc;
		this.log = log;
		this.access = access;
		this.items = items;
		this.people = people;
		this.groups = groups;
		this.lastAdmins = lastAdmins;
	}

	/**
	 * The first grant of a new organisation: Admin over the whole organisation; setup only.
	 *
	 * <p>Task 7a changes (carry-forwards from the Task 6 review), still to do:
	 * <ol>
	 * <li>Refuse with {@code CONFLICT} ("Organisation already set up") when the organisation already
	 * has any grant (select count(*) from grants where org_id = ?), so this public, unchecked method
	 * cannot be used to make anyone an admin of a live organisation.</li>
	 * <li>Log {@code new GrantSnapshot(id, adminRoleId, personId, null, null, personId)} instead of
	 * {@code Map.of(..)}, so the seed row has the same six keys as every other grant row.</li>
	 * </ol>
	 * Activity: system overload, actor null, {@code grant/create}, before null.
	 */
	@Transactional
	public UUID seedFirstAdmin(UUID orgId, UUID adminRoleId, UUID personId) {
		var id = jdbc.sql("""
				insert into grants(org_id, role_id, person_id, item_id, given_by)
				values (?, ?, ?, null, ?) returning id
				""")
				.param(orgId).param(adminRoleId).param(personId).param(personId)
				.query(UUID.class).single();
		log.record(orgId, null, "grant", id, "create", null,
				Map.of("id", id, "roleId", adminRoleId, "personId", personId, "givenBy", personId));
		return id;
	}

	/**
	 * Gives a role to one person or one group at one item (itemId null = the whole organisation).
	 *
	 * <p>Checks, in exactly this order (first failure wins; nothing is written on any failure):
	 * <ol>
	 * <li>{@code g == null}, {@code roleId == null}, or not exactly one of personId/groupId
	 * -> {@code INVALID} ("Give the role to one person or one group").</li>
	 * <li>{@code itemId != null} and not {@code items.exists(org, itemId)} -> {@code NOT_FOUND}.</li>
	 * <li>Role not in the actor's organisation -> {@code NOT_FOUND} ("Role not found").</li>
	 * <li>Person: {@code people.get(actor, personId)} (NOT_FOUND for other org/unknown); person
	 * inactive -> {@code INVALID} ("This person is not active"). Group: {@code groups.get(actor,
	 * groupId)} (NOT_FOUND).</li>
	 * <li>{@code !access.can(actor, ACCESS_MANAGE, itemId)} -> {@code FORBIDDEN}.</li>
	 * <li>The role's permissions are not all contained in {@code access.grantedAt(actor, itemId)}
	 * -> {@code FORBIDDEN} ("You cannot give permissions you do not hold"). Held means held through
	 * grants at that item or above it; the owner rule does NOT count here (a grant flows down to
	 * descendants, ownership does not, so counting it would let an owner give more than they hold).
	 * For itemId null only organisation-wide grants count.</li>
	 * <li>An identical grant (same org, role, person, group, item; nulls equal) exists -> return its
	 * id; no new row, no activity.</li>
	 * <li>Insert with {@code given_by = actor.personId()}; activity
	 * {@code log.record(actor, "grant", id, "create", null, new GrantSnapshot(..))}.</li>
	 * </ol>
	 * Steps 1-4 never reveal more than "not found"; there are no composite foreign keys in V6, so
	 * steps 2-4 are the only thing stopping a cross-organisation row. One transaction; exactly one
	 * activity row when a row is inserted, none otherwise.
	 */
	@Transactional
	public UUID grant(Actor actor, NewGrant g) {
		throw new UnsupportedOperationException("task 7a");
	}

	/**
	 * Takes a grant away.
	 *
	 * <p>Checks, in exactly this order:
	 * <ol>
	 * <li>Grant not in the actor's organisation (or already gone) -> {@code NOT_FOUND}.</li>
	 * <li>{@code !access.can(actor, ACCESS_MANAGE, grant.itemId)} -> {@code FORBIDDEN}.</li>
	 * <li>The grant's role permissions not all in {@code access.grantedAt(actor, grant.itemId)}
	 * -> {@code FORBIDDEN}.</li>
	 * <li>{@code lastAdmins.beforeRevoke(org, grantId)} -> {@code CONFLICT} ("The last admin cannot
	 * be removed"). It takes the organisation lock first.</li>
	 * <li>Delete (where id and org_id); activity
	 * {@code log.record(actor, "grant", id, "revoke", new GrantSnapshot(..), null)}.</li>
	 * </ol>
	 * One transaction; one activity row on success, none on any refusal.
	 */
	@Transactional
	public void revoke(Actor actor, UUID grantId) {
		throw new UnsupportedOperationException("task 7a");
	}

	/**
	 * The grants made at exactly this item (itemId null = organisation-wide grants), not inherited
	 * ones, ordered by created_at then id.
	 *
	 * <p>Checks: {@code itemId != null} and not in the actor's organisation -> {@code NOT_FOUND};
	 * then {@code !access.can(actor, ACCESS_MANAGE, itemId)} -> {@code FORBIDDEN}. Reads only rows
	 * with {@code org_id = actor.orgId()}. {@code who} = person name via {@code people.names} or
	 * group name via {@code groups.names}; {@code role} = role name; {@code givenBy} = person name via
	 * {@code people.names}. Read-only; writes no activity.
	 */
	public List<GrantView> list(Actor actor, UUID itemId) {
		throw new UnsupportedOperationException("task 7a");
	}
}
