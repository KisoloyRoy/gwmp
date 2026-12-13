package com.greenwave.work;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class WorkApplication {

	public static void main(String[] args) {
		// Keep the JVM on UTC so every database session gets a zone PostgreSQL accepts.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(WorkApplication.class, args);
	}

}
