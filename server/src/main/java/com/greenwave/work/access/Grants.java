package com.greenwave.work.access;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;
import com.greenwave.work.tree.Items;

/**
 * Who holds which role where. Grants enforce their own rules (callers do not pre-check): nobody
 * gives or takes away more than they hold, and the last organisation admin stays.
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
	 * <p>Refuses with {@code CONFLICT} ("Organisation already set up") when the organisation already
	 * has any grant, so this public, unchecked method cannot make anyone an admin of a live
	 * organisation. The row is logged with the same six-key shape as every other grant.
	 * Activity: system overload, actor null, {@code grant/create}, before null.
	 */
	@Transactional
	public UUID seedFirstAdmin(UUID orgId, UUID adminRoleId, UUID personId) {
		var existing = jdbc.sql("select count(*) from grants where org_id = ?")
				.param(orgId).query(Long.class).single();
		if (existing > 0) {
			throw new AppException(Code.CONFLICT, "Organisation already set up");
		}
		var id = jdbc.sql("""
				insert into grants(org_id, role_id, person_id, item_id, given_by)
				values (?, ?, ?, null, ?) returning id
				""")
				.param(orgId).param(adminRoleId).param(personId).param(personId)
				.query(UUID.class).single();
		log.record(orgId, null, "grant", id, "create", null,
				new GrantSnapshot(id, adminRoleId, personId, null, null, personId));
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
		if (g == null || g.roleId() == null || (g.personId() == null) == (g.groupId() == null)) {
			throw new AppException(Code.INVALID, "Give the role to one person or one group");
		}
		var orgId = actor.orgId();
		if (g.itemId() != null && !items.exists(orgId, g.itemId())) {
			throw new AppException(Code.NOT_FOUND, "Item not found");
		}
		var permissions = rolePermissions(orgId, g.roleId())
				.orElseThrow(() -> new AppException(Code.NOT_FOUND, "Role not found"));
		if (g.personId() != null) {
			if (!people.get(actor, g.personId()).active()) {
				throw new AppException(Code.INVALID, "This person is not active");
			}
		}
		else {
			groups.get(actor, g.groupId());
		}
		if (!access.can(actor, Permission.ACCESS_MANAGE, g.itemId())) {
			throw new AppException(Code.FORBIDDEN, "You do not have permission to do this");
		}
		if (!access.grantedAt(actor, g.itemId()).containsAll(permissions)) {
			throw new AppException(Code.FORBIDDEN, "You cannot give permissions you do not hold");
		}
		var existing = identical(orgId, g);
		if (existing.isPresent()) {
			return existing.get();
		}
		// ON CONFLICT keeps the transaction usable if an identical row was committed concurrently
		var inserted = jdbc.sql("""
				insert into grants(org_id, role_id, person_id, group_id, item_id, given_by)
				values (?, ?, ?, ?, ?, ?)
				on conflict on constraint grants_no_duplicate do nothing
				returning id
				""")
				.param(orgId).param(g.roleId()).param(g.personId()).param(g.groupId()).param(g.itemId())
				.param(actor.personId())
				.query(UUID.class).optional();
		if (inserted.isEmpty()) {
			// a concurrent revoke may have removed the conflicting row again
			return identical(orgId, g)
					.orElseThrow(() -> new AppException(Code.CONFLICT, "The grant changed; try again"));
		}
		var id = inserted.get();
		log.record(actor, "grant", id, "create", null,
				new GrantSnapshot(id, g.roleId(), g.personId(), g.groupId(), g.itemId(), actor.personId()));
		return id;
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
		var orgId = actor.orgId();
		var grant = snapshot(orgId, grantId)
				.orElseThrow(() -> new AppException(Code.NOT_FOUND, "Grant not found"));
		if (!access.can(actor, Permission.ACCESS_MANAGE, grant.itemId())) {
			throw new AppException(Code.FORBIDDEN, "You do not have permission to do this");
		}
		var permissions = rolePermissions(orgId, grant.roleId())
				.orElseThrow(() -> new AppException(Code.NOT_FOUND, "Grant not found"));
		if (!access.grantedAt(actor, grant.itemId()).containsAll(permissions)) {
			throw new AppException(Code.FORBIDDEN, "You cannot take away permissions you do not hold");
		}
		lastAdmins.beforeRevoke(orgId, grantId);
		var deleted = jdbc.sql("delete from grants where id = ? and org_id = ?")
				.param(grantId).param(orgId).update();
		if (deleted == 0) {
			// removed by a concurrent request while this one waited for the organisation lock
			throw new AppException(Code.NOT_FOUND, "Grant not found");
		}
		log.record(actor, "grant", grantId, "revoke", grant, null);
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
	@Transactional(readOnly = true)
	public List<GrantView> list(Actor actor, UUID itemId) {
		var orgId = actor.orgId();
		if (itemId != null && !items.exists(orgId, itemId)) {
			throw new AppException(Code.NOT_FOUND, "Item not found");
		}
		if (!access.can(actor, Permission.ACCESS_MANAGE, itemId)) {
			throw new AppException(Code.FORBIDDEN, "You do not have permission to do this");
		}
		var rows = jdbc.sql("""
				select g.id, g.person_id, g.group_id, r.name as role_name, g.given_by
				  from grants g join roles r on r.id = g.role_id and r.org_id = g.org_id
				 where g.org_id = ? and g.item_id is not distinct from ?
				 order by g.created_at, g.id
				""")
				.param(orgId).param(itemId)
				.query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("person_id", UUID.class),
						rs.getObject("group_id", UUID.class), rs.getString("role_name"),
						rs.getObject("given_by", UUID.class)))
				.list();
		var personIds = new HashSet<UUID>();
		var groupIds = new HashSet<UUID>();
		for (var row : rows) {
			if (row.personId() != null) {
				personIds.add(row.personId());
			}
			if (row.groupId() != null) {
				groupIds.add(row.groupId());
			}
			personIds.add(row.givenBy());
		}
		var personNames = people.names(orgId, personIds);
		var groupNames = groups.names(orgId, groupIds);
		var views = new ArrayList<GrantView>();
		for (var row : rows) {
			var who = row.personId() != null ? personNames.get(row.personId()) : groupNames.get(row.groupId());
			views.add(new GrantView(row.id(), who, row.role(), personNames.get(row.givenBy())));
		}
		return List.copyOf(views);
	}

	/** The id of an existing grant with exactly the same role, subject and item, if any. */
	private Optional<UUID> identical(UUID orgId, NewGrant g) {
		return jdbc.sql("""
				select id from grants
				 where org_id = ? and role_id = ? and person_id is not distinct from ?
				   and group_id is not distinct from ? and item_id is not distinct from ?
				""")
				.param(orgId).param(g.roleId()).param(g.personId()).param(g.groupId()).param(g.itemId())
				.query(UUID.class).optional();
	}

	private Optional<GrantSnapshot> snapshot(UUID orgId, UUID grantId) {
		return jdbc.sql("""
				select id, role_id, person_id, group_id, item_id, given_by
				  from grants where id = ? and org_id = ?
				""")
				.param(grantId).param(orgId)
				.query((rs, n) -> new GrantSnapshot(rs.getObject("id", UUID.class), rs.getObject("role_id", UUID.class),
						rs.getObject("person_id", UUID.class), rs.getObject("group_id", UUID.class),
						rs.getObject("item_id", UUID.class), rs.getObject("given_by", UUID.class)))
				.optional();
	}

	private Optional<Set<Permission>> rolePermissions(UUID orgId, UUID roleId) {
		return jdbc.sql("select array_to_string(permissions, ',') from roles where id = ? and org_id = ?")
				.param(roleId).param(orgId).query(String.class).optional()
				.map(Permission::fromCsv);
	}

	/** One row of the list query, before names are looked up. */
	private record Row(UUID id, UUID personId, UUID groupId, String role, UUID givenBy) {
	}
}
