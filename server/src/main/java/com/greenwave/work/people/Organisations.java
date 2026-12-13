package com.greenwave.work.people;

import java.util.Map;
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
		var id = jdbc.sql("insert into organisations(name) values (?) returning id")
				.param(trimmed).query(UUID.class).single();
		log.record(id, null, "organisation", id, "create", null, Map.of("id", id, "name", trimmed));
		return id;
	}
}
