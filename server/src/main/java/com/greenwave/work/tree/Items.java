package com.greenwave.work.tree;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;
import com.greenwave.work.shared.Limits;

/**
 * The place tree. Does not check permissions; the web layer and Access do that.
 */
@Service
public class Items {

	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final People people;

	Items(JdbcClient jdbc, ActivityLog log, People people) {
		this.jdbc = jdbc;
		this.log = log;
		this.people = people;
	}

	@Transactional
	public UUID create(Actor actor, String title, UUID parentId, UUID ownerId) {
		if (title == null || title.isBlank()) {
			throw new AppException(Code.INVALID, "Title is required");
		}
		if (parentId != null && !exists(actor.orgId(), parentId)) {
			throw new AppException(Code.NOT_FOUND, "Parent not found");
		}
		if (ownerId != null && !people.get(actor, ownerId).active()) {
			throw new AppException(Code.INVALID, "This person is not active");
		}
		var trimmed = title.trim();
		var id = jdbc.sql("""
				insert into work_items(org_id, parent_id, title, owner_id)
				values (?, ?, ?, ?) returning id
				""")
				.param(actor.orgId()).param(parentId).param(trimmed).param(ownerId)
				.query(UUID.class).single();
		log.record(actor, "item", id, "create", null, new ItemView(id, parentId, trimmed, ownerId));
		return id;
	}

	/**
	 * The item followed by each ancestor up to the root. Empty if the item is absent or belongs to
	 * another organisation. Every step of the walk is filtered by organisation; the depth cap is a
	 * backstop, since a parent must exist in the same organisation when an item is created.
	 */
	@Transactional(readOnly = true)
	public List<UUID> ancestorsAndSelf(UUID orgId, UUID itemId) {
		return jdbc.sql("""
				with recursive up(id, parent_id, depth) as (
				  select id, parent_id, 0 from work_items where id = :item and org_id = :org
				  union all
				  select w.id, w.parent_id, up.depth + 1 from work_items w join up on w.id = up.parent_id
				   where w.org_id = :org and up.depth < :max)
				select id from up order by depth
				""")
				.param("item", itemId).param("org", orgId).param("max", Limits.MAX_TREE_DEPTH)
				.query(UUID.class).list();
	}

	@Transactional(readOnly = true)
	public Optional<UUID> ownerOf(UUID orgId, UUID itemId) {
		return jdbc.sql("select owner_id from work_items where id = ? and org_id = ? and owner_id is not null")
				.param(itemId).param(orgId).query(UUID.class).optional();
	}

	@Transactional(readOnly = true)
	public boolean exists(UUID orgId, UUID itemId) {
		return jdbc.sql("select count(*) from work_items where id = ? and org_id = ?")
				.param(itemId).param(orgId).query(Long.class).single() > 0;
	}

	@Transactional(readOnly = true)
	public List<ItemView> all(UUID orgId) {
		return jdbc.sql("""
				select id, parent_id, title, owner_id from work_items
				where org_id = ? order by created_at, id
				""")
				.param(orgId)
				.query((rs, n) -> new ItemView(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
						rs.getString("title"), rs.getObject("owner_id", UUID.class)))
				.list();
	}
}
