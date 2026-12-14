package com.greenwave.work.people;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Service
public class Organisations {

	private final JdbcClient jdbc;
	private final ActivityLog log;

	Organisations(JdbcClient jdbc, ActivityLog log) {
		this.jdbc = jdbc;
		this.log = log;
	}

	@Transactional
	public UUID create(String name) {
		if (name == null || name.isBlank()) {
			throw new AppException(Code.INVALID, "Organisation name is required");
		}
		var trimmed = name.trim();
		var created = jdbc.sql("insert into organisations(name) values (?) returning id, time_zone")
				.param(trimmed)
				.query((rs, n) -> new Snapshot(rs.getObject("id", UUID.class), trimmed, rs.getString("time_zone")))
				.single();
		log.record(created.id(), null, "organisation", created.id(), "create", null, created);
		return created.id();
	}

	/** Activity payload for a new organisation. */
	record Snapshot(UUID id, String name, String timeZone) {
	}
}
