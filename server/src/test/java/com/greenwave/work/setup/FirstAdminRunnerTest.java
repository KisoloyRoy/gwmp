package com.greenwave.work.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.IntegrationTest;
import com.greenwave.work.people.NewPerson;

class FirstAdminRunnerTest extends IntegrationTest {

	private static final String PW = "correct-horse-battery";

	@Autowired FirstAdminRunner runner;
	@Autowired OrganisationSetup setup;
	@Autowired JdbcClient jdbc;

	private long organisations() {
		return jdbc.sql("select count(*) from organisations").query(Long.class).single();
	}

	private long people() {
		return jdbc.sql("select count(*) from people").query(Long.class).single();
	}

	@Test void createsTheOrganisationAndItsAdminWhenEmptyAndAllVariablesSet() {
		var created = runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW);

		assertThat(created).isTrue();
		assertThat(organisations()).isEqualTo(1);
		assertThat(jdbc.sql("select name from organisations").query(String.class).single()).isEqualTo("Acme");
		assertThat(jdbc.sql("select count(*) from grants g join roles r on r.id = g.role_id where r.name = 'Admin' and g.item_id is null")
				.query(Long.class).single()).isEqualTo(1);
	}

	@Test void doesNothingWhenAnOrganisationAlreadyExists() {
		setup.create("Existing", new NewPerson("Bob", "bob@existing.test", PW, null));
		var peopleBefore = people();

		var created = runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW);

		assertThat(created).isFalse();
		assertThat(organisations()).isEqualTo(1);
		assertThat(people()).isEqualTo(peopleBefore);
		assertThat(jdbc.sql("select count(*) from organisations where name = 'Acme'").query(Long.class).single()).isZero();
	}

	@Test void doesNothingWhenAnyVariableIsMissingOrBlank() {
		assertThat(runner.createFirstAdmin(null, "Ann", "ann@acme.test", PW)).isFalse();
		assertThat(runner.createFirstAdmin("Acme", "", "ann@acme.test", PW)).isFalse();
		assertThat(runner.createFirstAdmin("Acme", "Ann", "   ", PW)).isFalse();
		assertThat(runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", null)).isFalse();

		assertThat(organisations()).isZero();
		assertThat(people()).isZero();
	}

	@Test void secondRunCreatesNoSecondOrganisation() {
		assertThat(runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW)).isTrue();

		assertThat(runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW)).isFalse();
		assertThat(runner.createFirstAdmin("Other", "Eve", "eve@other.test", PW)).isFalse();

		assertThat(organisations()).isEqualTo(1);
		assertThat(people()).isEqualTo(1);
	}

	@Test void aShortPasswordStopsStartUpWithAMessageThatDoesNotEchoIt() {
		assertThatThrownBy(() -> runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", "short-pw"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Password must be at least 12 characters")
				.hasMessageNotContaining("short-pw")
				.hasNoCause();

		assertThat(organisations()).isZero();
	}
}
