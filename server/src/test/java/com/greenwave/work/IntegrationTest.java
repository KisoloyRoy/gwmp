package com.greenwave.work;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
public abstract class IntegrationTest {

	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

	static {
		POSTGRES.start();
	}

	@Autowired
	private JdbcClient testJdbc;

	@BeforeEach
	void emptyAllTables() {
		List<String> tables = testJdbc.sql("""
				select table_name from information_schema.tables
				where table_schema = 'public' and table_type = 'BASE TABLE'
				  and table_name <> 'flyway_schema_history'
				  and table_name not like 'spring\\_session%'
				""").query(String.class).list();
		if (!tables.isEmpty()) {
			var quoted = tables.stream().map(t -> "\"" + t + "\"").toList();
			testJdbc.sql("truncate table " + String.join(", ", quoted) + " cascade").update();
		}
	}
}
