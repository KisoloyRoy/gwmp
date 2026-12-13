package com.greenwave.work.access;

import static com.greenwave.work.access.Permission.*;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;

@Service
public class Roles {

	private final JdbcClient jdbc;
	private final ActivityLog log;

	Roles(JdbcClient jdbc, ActivityLog log) {
		this.jdbc = jdbc;
		this.log = log;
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
}
