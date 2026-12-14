package com.greenwave.work;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class WorkApplication {

	public static void main(String[] args) {
		// JVM default is UTC (PostgreSQL rejects some host zones); per-organisation dates must use the organisation's time zone explicitly, and tests must run via Maven (surefire sets -Duser.timezone=UTC).
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(WorkApplication.class, args);
	}

}
