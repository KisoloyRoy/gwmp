package com.greenwave.work.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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

	/** Captures the runner's log events so a test can check what was logged (never a value, only names). */
	private List<ILoggingEvent> capture(Callable<?> action) throws Exception {
		var logger = (Logger) LoggerFactory.getLogger(FirstAdminRunner.class);
		var appender = new ListAppender<ILoggingEvent>();
		appender.start();
		logger.addAppender(appender);
		try {
			action.call();
			return List.copyOf(appender.list);
		} finally {
			logger.detachAppender(appender);
		}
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

	@Test void doesNothingWhenAllVariablesAreMissingOrBlank() throws Exception {
		var logged = capture(() -> {
			assertThat(runner.createFirstAdmin(null, null, null, null)).isFalse();
			assertThat(runner.createFirstAdmin("", " ", "", "")).isFalse();
			return null;
		});

		assertThat(organisations()).isZero();
		assertThat(people()).isZero();
		assertThat(logged).noneMatch(e -> e.getLevel() == Level.WARN);
	}

	@Test void aPartialConfigurationCreatesNothingAndWarnsWithTheMissingNamesOnly() throws Exception {
		var logged = capture(() -> runner.createFirstAdmin("Acme", "Ann", "", PW));

		assertThat(organisations()).isZero();
		var warnings = logged.stream().filter(e -> e.getLevel() == Level.WARN).toList();
		assertThat(warnings).hasSize(1);
		var message = warnings.getFirst().getFormattedMessage();
		assertThat(message).contains("ADMIN_EMAIL").doesNotContain("ORG_NAME").doesNotContain("ADMIN_NAME")
				.doesNotContain("ADMIN_PASSWORD").doesNotContain(PW).doesNotContain("Acme").doesNotContain("Ann");
	}

	@Test void secondRunCreatesNoSecondOrganisation() {
		assertThat(runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW)).isTrue();

		assertThat(runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW)).isFalse();
		assertThat(runner.createFirstAdmin("Other", "Eve", "eve@other.test", PW)).isFalse();

		assertThat(organisations()).isEqualTo(1);
		assertThat(people()).isEqualTo(1);
	}

	@Test void twoConcurrentRunsCreateExactlyOneOrganisation() throws Exception {
		var pool = Executors.newFixedThreadPool(2);
		try {
			var start = new CyclicBarrier(2);
			Callable<Boolean> first = () -> {
				start.await();
				return runner.createFirstAdmin("Acme", "Ann", "ann@acme.test", PW);
			};
			Callable<Boolean> second = () -> {
				start.await();
				return runner.createFirstAdmin("Other", "Eve", "eve@other.test", PW);
			};
			var results = pool.invokeAll(List.of(first, second));
			var created = results.stream().filter(f -> {
				try {
					return f.get();
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}).count();

			assertThat(created).isEqualTo(1);
			assertThat(organisations()).isEqualTo(1);
			assertThat(people()).isEqualTo(1);
		} finally {
			pool.shutdownNow();
		}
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
