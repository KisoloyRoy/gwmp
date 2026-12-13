package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Service
public class Roles {

	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final Access access;
	private final LastAdmins lastAdmins;

	Roles(JdbcClient jdbc, ActivityLog log, Access access, LastAdmins lastAdmins) {
		this.jdbc = jdbc;
		this.log = log;
		this.access = access;
		this.lastAdmins = lastAdmins;
	}

	/** Creates the five default roles for a new organisation; setup only. Returns role ids by name. */
	@Transactional
	public Map<String, UUID> seedDefaults(UUID orgId) {
		var defaults = new LinkedHashMap<String, Set<Permission>>();
		defaults.put("Admin", EnumSet.allOf(Permission.class));
		defaults.put("Project Manager", EnumSet.of(WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, ACCESS_MANAGE));
		defaults.put("Team Lead", EnumSet.of(WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE));
		defaults.put("Contributor", EnumSet.of(WORK_VIEW, WORK_CREATE, WORK_EDIT));
		defaults.put("Viewer", EnumSet.of(WORK_VIEW));
		var ids = new LinkedHashMap<String, UUID>();
		defaults.forEach((name, permissions) -> {
			var csv = permissions.stream().map(Permission::name).collect(Collectors.joining(","));
			var id = jdbc.sql("""
					insert into roles(org_id, name, permissions)
					values (?, ?, cast(string_to_array(?, ',') as text[])) returning id
					""")
					.param(orgId).param(name).param(csv).query(UUID.class).single();
			ids.put(name, id);
			log.record(orgId, null, "role", id, "create", null,
					new RoleView(id, name, new TreeSet<>(permissions)));
		});
		return ids;
	}

	/**
	 * The roles of the actor's organisation, ordered by name then id. Open to any actor of that
	 * organisation (picker data); never returns another organisation's roles. Permissions are returned
	 * as a sorted set (TreeSet, enum order). Read-only.
	 */
	@Transactional(readOnly = true)
	public List<RoleView> list(Actor actor) {
		return jdbc.sql("""
				select id, name, array_to_string(permissions, ',') as perms
				  from roles where org_id = ? order by name, id
				""")
				.param(actor.orgId())
				.query((rs, n) -> new RoleView(rs.getObject("id", UUID.class), rs.getString("name"),
						new TreeSet<>(Permission.fromCsv(rs.getString("perms")))))
				.list();
	}

	/**
	 * Replaces a role's permission set; affects every existing grant of the role immediately
	 * (Review Focus 4).
	 *
	 * <p>Checks, in exactly this order (first failure wins; nothing is written on any failure):
	 * <ol>
	 * <li>{@code permissions == null}, empty, or containing null -> {@code INVALID}.</li>
	 * <li>{@code !access.can(actor, ORG_MANAGE, null)} -> {@code FORBIDDEN}. Organisation-wide only:
	 * itemId MUST be null, so an item-scoped Admin grant never edits roles. Checked before the role
	 * is resolved, so a non-admin learns nothing about which role ids exist.</li>
	 * <li>Role not in the actor's organisation -> {@code NOT_FOUND}.</li>
	 * <li>Added = new minus old. Added not all in {@code access.grantedAt(actor, null)} ->
	 * {@code FORBIDDEN} (nobody grants more than they hold; this also stops an editor adding to the
	 * role they themselves hold). Permissions kept or removed need not be held.</li>
	 * <li>ORG_MANAGE in old and not in new -> {@code lastAdmins.beforeRoleChange(org, roleId)}
	 * ({@code CONFLICT} if no organisation admin would remain). It takes the organisation lock.</li>
	 * <li>Update {@code roles.permissions} (where id and org_id); activity
	 * {@code log.record(actor, "role", roleId, "update", beforeView, afterView)} where both are
	 * {@link RoleView} with a TreeSet of permissions. Returns afterView.</li>
	 * </ol>
	 * An update that changes nothing (same set) returns the view and writes no activity.
	 */
	@Transactional
	public RoleView update(Actor actor, UUID roleId, Set<Permission> permissions) {
		if (permissions == null || permissions.isEmpty() || permissions.stream().anyMatch(Objects::isNull)) {
			throw new AppException(Code.INVALID, "Choose at least one permission");
		}
		var orgId = actor.orgId();
		if (!access.can(actor, ORG_MANAGE, null)) {
			throw new AppException(Code.FORBIDDEN, "You do not have permission to do this");
		}
		// FOR NO KEY UPDATE: the stored set is read as committed now, and concurrent edits of this role
		// queue up; grant inserts (FOR KEY SHARE through the foreign key) are not blocked
		var current = jdbc.sql("""
				select id, name, array_to_string(permissions, ',') as perms
				  from roles where id = ? and org_id = ? for no key update
				""")
				.param(roleId).param(orgId)
				.query((rs, n) -> new RoleView(rs.getObject("id", UUID.class), rs.getString("name"),
						new TreeSet<>(Permission.fromCsv(rs.getString("perms")))))
				.optional()
				.orElseThrow(() -> new AppException(Code.NOT_FOUND, "Role not found"));
		var wanted = new TreeSet<>(permissions);
		var added = new TreeSet<>(wanted);
		added.removeAll(current.permissions());
		if (!access.grantedAt(actor, null).containsAll(added)) {
			throw new AppException(Code.FORBIDDEN, "You cannot give permissions you do not hold");
		}
		if (current.permissions().contains(ORG_MANAGE) && !wanted.contains(ORG_MANAGE)) {
			lastAdmins.beforeRoleChange(orgId, roleId);
		}
		if (wanted.equals(current.permissions())) {
			return current;
		}
		jdbc.sql("update roles set permissions = cast(string_to_array(?, ',') as text[]) where id = ? and org_id = ?")
				.param(Permission.toCsv(wanted)).param(roleId).param(orgId).update();
		var after = new RoleView(roleId, current.name(), wanted);
		log.record(actor, "role", roleId, "update", current, after);
		return after;
	}
}
