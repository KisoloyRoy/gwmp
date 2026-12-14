package com.greenwave.work;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class DatabaseTest extends IntegrationTest {

	@Autowired
	JdbcClient jdbc;

	@Test
	void organisationGetsTheDefaultTimeZone() {
		var zone = jdbc.sql("insert into organisations(name) values ('A') returning time_zone")
				.query(String.class).single();
		assertThat(zone).isEqualTo("Asia/Kolkata");
	}
}
