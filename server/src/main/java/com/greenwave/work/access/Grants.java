package com.greenwave.work.access;

import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;

@Service
public class Grants {

	private final JdbcClient jdbc;
	private final ActivityLog log;

	Grants(JdbcClient jdbc, ActivityLog log) {
		this.jdbc = jdbc;
		this.log = log;
	}

	/** The first grant of a new organisation: Admin over the whole organisation; setup only. */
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
}
