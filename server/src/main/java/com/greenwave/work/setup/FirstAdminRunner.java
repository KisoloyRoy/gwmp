package com.greenwave.work.setup;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.greenwave.work.people.NewPerson;
import com.greenwave.work.shared.AppException;

/**
 * On start-up, creates the first organisation and its admin when the database has no organisation yet
 * and the ORG_NAME, ADMIN_NAME, ADMIN_EMAIL and ADMIN_PASSWORD variables are all set. Otherwise does nothing.
 * Never logs the password.
 */
@Component
class FirstAdminRunner implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(FirstAdminRunner.class);

	private final OrganisationSetup setup;
	private final JdbcClient jdbc;
	private final String orgName;
	private final String adminName;
	private final String adminEmail;
	private final String adminPassword;

	FirstAdminRunner(OrganisationSetup setup, JdbcClient jdbc,
			@Value("${ORG_NAME:}") String orgName,
			@Value("${ADMIN_NAME:}") String adminName,
			@Value("${ADMIN_EMAIL:}") String adminEmail,
			@Value("${ADMIN_PASSWORD:}") String adminPassword) {
		this.setup = setup;
		this.jdbc = jdbc;
		this.orgName = orgName;
		this.adminName = adminName;
		this.adminEmail = adminEmail;
		this.adminPassword = adminPassword;
	}

	@Override
	public void run(ApplicationArguments args) {
		createFirstAdmin(orgName, adminName, adminEmail, adminPassword);
	}

	/**
	 * Creates the organisation and its first admin only if no organisation exists and every value is present.
	 * Returns true when it created them. Throws IllegalStateException, without the password, if creation fails.
	 */
	boolean createFirstAdmin(String orgName, String adminName, String adminEmail, String adminPassword) {
		if (organisationExists()) {
			return false;
		}
		var missing = missingVariables(orgName, adminName, adminEmail, adminPassword);
		if (!missing.isEmpty()) {
			log.info("No organisation exists and the first admin is not configured; set {} to create one on start-up",
					String.join(", ", missing));
			return false;
		}
		try {
			setup.create(orgName.trim(), new NewPerson(adminName.trim(), adminEmail.trim(), adminPassword, null));
		} catch (AppException e) {
			// Deliberately no cause and no password in the message: the stack trace must not echo the password.
			throw new IllegalStateException("First admin was not created: " + e.getMessage()
					+ ". Fix ORG_NAME, ADMIN_NAME, ADMIN_EMAIL or ADMIN_PASSWORD and start again.");
		}
		log.info("Created the organisation '{}' with its first admin", orgName.trim());
		return true;
	}

	private boolean organisationExists() {
		return jdbc.sql("select count(*) from organisations").query(Long.class).single() > 0;
	}

	private static List<String> missingVariables(String orgName, String adminName, String adminEmail, String adminPassword) {
		var missing = new ArrayList<String>();
		if (isBlank(orgName)) missing.add("ORG_NAME");
		if (isBlank(adminName)) missing.add("ADMIN_NAME");
		if (isBlank(adminEmail)) missing.add("ADMIN_EMAIL");
		if (isBlank(adminPassword)) missing.add("ADMIN_PASSWORD");
		return missing;
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}
}
