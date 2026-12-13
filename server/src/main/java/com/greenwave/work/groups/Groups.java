package com.greenwave.work.groups;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Service
public class Groups {

	private final JdbcClient jdbc;
	private final ActivityLog log;
	private final People people;
	private final ObjectProvider<MembershipGuard> guards;

	Groups(JdbcClient jdbc, ActivityLog log, People people, ObjectProvider<MembershipGuard> guards) {
		this.jdbc = jdbc;
		this.log = log;
		this.people = people;
		this.guards = guards;
	}

	@Transactional
	public UUID create(Actor actor, String name, Kind kind, UUID leadId) {
		var trimmed = name == null ? "" : name.trim();
		if (trimmed.isEmpty()) {
			throw new AppException(Code.INVALID, "Name is required");
		}
		if (kind == null) {
			throw new AppException(Code.INVALID, "Kind is required");
		}
		if (kind == Kind.TEAM && leadId == null) {
			throw new AppException(Code.INVALID, "A team needs a lead");
		}
		if (leadId != null) {
			people.get(actor, leadId);
		}
		if (jdbc.sql("select count(*) from groups where org_id = ? and name = ?")
				.param(actor.orgId()).param(trimmed).query(Long.class).single() > 0) {
			throw new AppException(Code.CONFLICT, "A group with this name already exists");
		}
		UUID id;
		try {
			id = jdbc.sql("""
					insert into groups(org_id, name, kind, lead_id) values (?, ?, ?, ?) returning id
					""")
					.param(actor.orgId()).param(trimmed).param(kind.name()).param(leadId)
					.query(UUID.class).single();
		}
		catch (DuplicateKeyException e) {
			throw new AppException(Code.CONFLICT, "A group with this name already exists");
		}
		log.record(actor, "group", id, "create", null, new Snapshot(id, trimmed, kind, leadId));
		return id;
	}

	@Transactional
	public void addMember(Actor actor, UUID groupId, UUID personId) {
		requireGroup(actor.orgId(), groupId);
		people.get(actor, personId);
		int inserted = jdbc.sql("""
				insert into group_members(org_id, group_id, person_id) values (?, ?, ?)
				on conflict do nothing
				""")
				.param(actor.orgId()).param(groupId).param(personId).update();
		if (inserted > 0) {
			log.record(actor, "group", groupId, "add_member", null, new MemberRef(personId));
		}
	}

	@Transactional
	public void removeMember(Actor actor, UUID groupId, UUID personId) {
		requireGroup(actor.orgId(), groupId);
		people.get(actor, personId);
		if (!memberIds(actor.orgId(), groupId).contains(personId)) {
			return;
		}
		guards.orderedStream().forEach(g -> g.beforeRemove(actor.orgId(), groupId, personId));
		var removed = jdbc.sql("delete from group_members where org_id = ? and group_id = ? and person_id = ?")
				.param(actor.orgId()).param(groupId).param(personId).update();
		if (removed != 1) {
			// removed by a concurrent request first: same as the "not a member" path above
			return;
		}
		log.record(actor, "group", groupId, "remove_member", new MemberRef(personId), null);
	}

	/** Group ids the person belongs to in the actor's organisation, by group name. */
	@Transactional(readOnly = true)
	public List<UUID> of(Actor actor, UUID personId) {
		return jdbc.sql("""
				select m.group_id from group_members m join groups g on g.id = m.group_id
				where m.org_id = ? and m.person_id = ? order by g.name, g.id
				""")
				.param(actor.orgId()).param(personId).query(UUID.class).list();
	}

	@Transactional(readOnly = true)
	public GroupView get(Actor actor, UUID groupId) {
		return find(actor.orgId(), groupId).orElseThrow(() -> new AppException(Code.NOT_FOUND, "Group not found"));
	}

	@Transactional(readOnly = true)
	public List<GroupView> list(Actor actor) {
		return jdbc.sql("select id, name, kind, lead_id from groups where org_id = ? order by name, id")
				.param(actor.orgId()).query((rs, n) -> view(actor.orgId(), rs.getObject("id", UUID.class),
						rs.getString("name"), rs.getString("kind"), rs.getObject("lead_id", UUID.class)))
				.list();
	}

	/** Union of the members of the given groups in one organisation. */
	@Transactional(readOnly = true)
	public Set<UUID> members(UUID orgId, Collection<UUID> groupIds) {
		if (groupIds == null || groupIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(jdbc.sql("""
				select person_id from group_members
				where org_id = ? and group_id = any(cast(string_to_array(?, ',') as uuid[]))
				""")
				.param(orgId).param(csv(groupIds)).query(UUID.class).list());
	}

	@Transactional(readOnly = true)
	public Map<UUID, String> names(UUID orgId, Collection<UUID> groupIds) {
		if (groupIds == null || groupIds.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				select id, name from groups
				where org_id = ? and id = any(cast(string_to_array(?, ',') as uuid[]))
				""")
				.param(orgId).param(csv(groupIds))
				.query((rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("name"))).list()
				.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, HashMap::new));
	}

	private Optional<GroupView> find(UUID orgId, UUID groupId) {
		return jdbc.sql("select id, name, kind, lead_id from groups where id = ? and org_id = ?")
				.param(groupId).param(orgId)
				.query((rs, n) -> view(orgId, rs.getObject("id", UUID.class), rs.getString("name"),
						rs.getString("kind"), rs.getObject("lead_id", UUID.class)))
				.optional();
	}

	private GroupView view(UUID orgId, UUID id, String name, String kind, UUID leadId) {
		return new GroupView(id, name, Kind.valueOf(kind), leadId, List.copyOf(memberIds(orgId, id)));
	}

	private List<UUID> memberIds(UUID orgId, UUID groupId) {
		return jdbc.sql("select person_id from group_members where org_id = ? and group_id = ? order by person_id")
				.param(orgId).param(groupId).query(UUID.class).list();
	}

	private void requireGroup(UUID orgId, UUID groupId) {
		if (jdbc.sql("select count(*) from groups where id = ? and org_id = ?")
				.param(groupId).param(orgId).query(Long.class).single() == 0) {
			throw new AppException(Code.NOT_FOUND, "Group not found");
		}
	}

	private static String csv(Collection<UUID> ids) {
		return ids.stream().filter(Objects::nonNull).map(UUID::toString).collect(Collectors.joining(","));
	}

	/** Activity payload for a new group. */
	record Snapshot(UUID id, String name, Kind kind, UUID leadId) {
	}

	/** Activity payload for a membership change. */
	record MemberRef(UUID personId) {
	}
}
