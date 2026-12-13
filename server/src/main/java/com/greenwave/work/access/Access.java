package com.greenwave.work.access;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.greenwave.work.groups.Groups;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;
import com.greenwave.work.tree.Items;

/**
 * The one permission check. Permissions only add: there are no deny rules. Item, ownership and
 * membership facts come from their own modules; this class reads only roles and grants.
 */
@Service
public class Access {

	private final JdbcClient jdbc;
	private final Items items;
	private final Groups groups;

	Access(JdbcClient jdbc, Items items, Groups groups) {
		this.jdbc = jdbc;
		this.items = items;
		this.groups = groups;
	}

	/**
	 * May the actor do this to the item? A null item means the organisation as a whole and is
	 * satisfied only by organisation-wide grants. An item that is unknown or belongs to another
	 * organisation answers false.
	 */
	public boolean can(Actor actor, Permission permission, UUID itemId) {
		if (actor == null || actor.orgId() == null || actor.personId() == null || permission == null) {
			return false;
		}
		List<UUID> scope = List.of();
		if (itemId != null) {
			scope = items.ancestorsAndSelf(actor.orgId(), itemId);
			if (scope.isEmpty()) {
				return false;
			}
			if ((permission == Permission.WORK_VIEW || permission == Permission.WORK_EDIT)
					&& items.ownerOf(actor.orgId(), itemId).filter(actor.personId()::equals).isPresent()) {
				return true;
			}
		}
		var groupIds = groups.of(actor, actor.personId());
		return jdbc.sql("""
				select exists (
				  select 1 from grants g join roles r on r.id = g.role_id and r.org_id = g.org_id
				   where g.org_id = :org
				     and (g.person_id = :person
				          or g.group_id = any(cast(string_to_array(:groups, ',') as uuid[])))
				     and (g.item_id is null
				          or g.item_id = any(cast(string_to_array(:scope, ',') as uuid[])))
				     and :perm = any(r.permissions))
				""")
				.param("org", actor.orgId()).param("person", actor.personId())
				.param("groups", csv(groupIds)).param("scope", csv(scope)).param("perm", permission.name())
				.query(Boolean.class).single();
	}

	/** NOT_FOUND if the item is not in the actor's organisation, then FORBIDDEN if not allowed. */
	public void require(Actor actor, Permission permission, UUID itemId) {
		if (itemId != null && (actor == null || !items.exists(actor.orgId(), itemId))) {
			throw new AppException(Code.NOT_FOUND, "Item not found");
		}
		if (!can(actor, permission, itemId)) {
			throw new AppException(Code.FORBIDDEN, "You do not have permission to do this");
		}
	}

	private static String csv(Collection<UUID> ids) {
		return ids.stream().filter(Objects::nonNull).map(UUID::toString).collect(Collectors.joining(","));
	}
}
