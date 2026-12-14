package com.greenwave.work.people;

import static com.greenwave.work.Fixtures.PW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.greenwave.work.Fixtures;
import com.greenwave.work.activity.ActivityLog;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;

@Import(Fixtures.class)
class PeopleTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired People people;
	@Autowired JdbcClient jdbc;

	@Autowired ActivityLog log;
	@Autowired PlatformTransactionManager txManager;
	@Autowired javax.sql.DataSource dataSource;
	@Autowired PasswordEncoder encoder;
	@Autowired ObjectProvider<DeactivationGuard> guards;

	@MockitoBean DeactivationGuard guard;

	@Test void emailIsOneIdentity() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.create(a, new NewPerson("X", " ANN@A.test ", PW, null)))
				.extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void emailIsOneIdentityAcrossOrganisations() {
		fx.org("A");
		var b = fx.org("B");
		assertThatThrownBy(() -> people.create(b, new NewPerson("X", "ann@a.test", PW, null)))
				.extracting("code").isEqualTo(Code.CONFLICT);
	}

	@Test void emailIsStoredTrimmedAndLowerCased() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "  CY@A.Test ", PW, null));
		assertThat(people.get(a, id).email()).isEqualTo("cy@a.test");
	}

	@Test void anotherOrganisationCannotReadAPerson() {
		var a = fx.org("A"); var b = fx.org("B");
		assertThatThrownBy(() -> people.get(b, a.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void anotherOrganisationCannotDeactivateAPerson() {
		var a = fx.org("A"); var b = fx.org("B");
		assertThatThrownBy(() -> people.deactivate(b, a.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
		assertThat(people.get(a, a.personId()).active()).isTrue();
	}

	@Test void creationIsLoggedWithoutTheHash() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var after = jdbc.sql("select after::text from activity where entity_id = ?").param(id)
				.query(String.class).single();
		assertThat(after).doesNotContain("argon2").contains("cy@a.test");
	}

	@Test void shortPasswordIsInvalid() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "cy@a.test", "short-pw-11", null)))
				.extracting("code").isEqualTo(Code.INVALID);
	}

	@Test void managerMustBeInTheSameOrganisation() {
		var a = fx.org("A"); var b = fx.org("B");
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "cy@a.test", PW, b.personId())))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void passwordIsHashedAndCredentialsAreFound() {
		var a = fx.org("A");
		var c = people.findCredentials(" ANN@a.test ").orElseThrow();
		assertThat(c.personId()).isEqualTo(a.personId());
		assertThat(c.orgId()).isEqualTo(a.orgId());
		assertThat(c.passwordHash()).startsWith("$argon2");
		assertThat(c.active()).isTrue();
		assertThat(people.findCredentials("nobody@a.test")).isEmpty();
	}

	@Test void deactivationIsLoggedAndGuardsRun() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		people.deactivate(a, id);
		assertThat(people.get(a, id).active()).isFalse();
		assertThat(people.isActive(a.orgId(), id)).isFalse();
		org.mockito.Mockito.verify(guard).check(a.orgId(), id);
		var n = jdbc.sql("select count(*) from activity where entity_id = ? and action = 'deactivate'")
				.param(id).query(Long.class).single();
		assertThat(n).isEqualTo(1);
	}

	@Test void aRefusingGuardBlocksDeactivation() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		org.mockito.Mockito.doThrow(new AppException(Code.CONFLICT, "last admin"))
				.when(guard).check(a.orgId(), id);
		assertThatThrownBy(() -> people.deactivate(a, id)).extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(people.get(a, id).active()).isTrue();
	}

	@Test void authenticateReturnsTheActorForTheRightPassword() {
		var a = fx.org("A");
		assertThat(people.authenticate(" ANN@A.test ", PW)).contains(a);
	}

	@Test void authenticateRefusesWrongPasswordAndUnknownEmail() {
		fx.org("A");
		assertThat(people.authenticate("ann@a.test", "wrong-password-123")).isEmpty();
		assertThat(people.authenticate("nobody@a.test", PW)).isEmpty();
		assertThat(people.authenticate("ann@a.test", null)).isEmpty();
	}

	@Test void authenticateRefusesADeactivatedPerson() {
		var a = fx.org("A");
		people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		var cy = people.findCredentials("cy@a.test").orElseThrow().personId();
		people.deactivate(a, cy);
		assertThat(people.authenticate("cy@a.test", PW)).isEmpty();
	}

	@Test void organisationAndFirstAdminAreLoggedWithNoActor() {
		var a = fx.org("A");
		var n = jdbc.sql("select count(*) from activity where actor_id is null and org_id = ? and entity in ('organisation','person')")
				.param(a.orgId()).query(Long.class).single();
		assertThat(n).isEqualTo(2);
	}

	@Test void secondDeactivateIsANoOp() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		people.deactivate(a, id);
		people.deactivate(a, id);
		org.mockito.Mockito.verify(guard, org.mockito.Mockito.times(1)).check(a.orgId(), id);
		var n = jdbc.sql("select count(*) from activity where entity_id = ? and action = 'deactivate'")
				.param(id).query(Long.class).single();
		assertThat(n).isEqualTo(1);
	}

	@Test void aRefusingGuardLeavesNoActivityRow() {
		var a = fx.org("A");
		var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		org.mockito.Mockito.doThrow(new AppException(Code.CONFLICT, "last admin"))
				.when(guard).check(a.orgId(), id);
		assertThatThrownBy(() -> people.deactivate(a, id)).isInstanceOf(AppException.class);
		var n = jdbc.sql("select count(*) from activity where entity_id = ? and action = 'deactivate'")
				.param(id).query(Long.class).single();
		assertThat(n).isZero();
	}

	@Test void unknownIdIsNotFound() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.get(a, UUID.randomUUID())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void controlCharacterEmailIsInvalid() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "\u0001cy@a.test", PW, null)))
				.extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "cy@a.test\u001b", PW, null)))
				.extracting("code").isEqualTo(Code.INVALID);
	}

	@Test void nonAsciiEmailIsInvalidAndNeverSignsIn() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "\u0130@x.com", PW, null)))
				.extracting("code").isEqualTo(Code.INVALID);
		assertThat(people.authenticate("\u0130@x.com", PW)).isEmpty();
		assertThat(people.authenticate("\u0001ann@a.test", PW)).isEmpty();
	}

	@Test void normaliserIsTheSingleDefinition() {
		assertThat(People.normaliseEmail("\u0001 A@X.com ")).isEqualTo("a@x.com");
		assertThat(People.normaliseEmail(null)).isEmpty();
	}

	@Test void saturatedHashingSlotsGiveTooManyAndReleaseCleanly() {
		var a = fx.org("A");
		var small = new People(jdbc, log, encoder, guards, new TransactionTemplate(txManager), 1, Duration.ofMillis(100));
		var slots = small.hashingSlots();
		slots.acquireUninterruptibly();
		assertThatThrownBy(() -> small.authenticate("ann@a.test", PW)).extracting("code").isEqualTo(Code.TOO_MANY);
		assertThatThrownBy(() -> small.addFirst(a.orgId(), new NewPerson("Dee", "dee@a.test", PW, null)))
				.extracting("code").isEqualTo(Code.TOO_MANY);
		slots.release();
		assertThat(small.authenticate("ann@a.test", PW)).contains(a);
		assertThat(slots.availablePermits()).isEqualTo(1);
	}

	@Test void waitingForAHashingSlotHoldsNoConnection() throws Exception {
		var a = fx.org("A");
		var small = new People(jdbc, log, encoder, guards, new TransactionTemplate(txManager), 1, Duration.ofSeconds(3));
		small.hashingSlots().acquireUninterruptibly();
		var pool = dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class).getHikariPoolMXBean();
		var exec = java.util.concurrent.Executors.newFixedThreadPool(16);
		try {
			var results = new java.util.ArrayList<java.util.concurrent.Future<Code>>();
			for (int i = 0; i < 16; i++) {
				var n = i;
				results.add(exec.submit(() -> {
					try {
						if (n % 2 == 0) {
							small.authenticate("nobody" + n + "@a.test", PW);
						}
						else {
							small.create(a, new NewPerson("P" + n, "p" + n + "@a.test", PW, null));
						}
						return null;
					}
					catch (AppException e) {
						return e.code();
					}
				}));
			}
			Thread.sleep(800); // all 16 are now blocked waiting for the single, held permit
			assertThat(pool.getActiveConnections()).isZero();
			assertThat(jdbc.sql("select 1").query(Integer.class).single()).isEqualTo(1);
			for (var f : results) {
				assertThat(f.get()).isEqualTo(Code.TOO_MANY);
			}
		}
		finally {
			exec.shutdownNow();
			small.hashingSlots().release();
		}
		assertThat(jdbc.sql("select count(*) from people where email like 'p%@a.test'").query(Long.class).single())
				.isZero();
	}

	@Test void duplicateEmailIsConflictAndLeavesOneRowAndOneLog() {
		var a = fx.org("A");
		people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy2", " CY@a.test ", PW, null)))
				.extracting("code").isEqualTo(Code.CONFLICT);
		assertThat(jdbc.sql("select count(*) from people where email = 'cy@a.test'").query(Long.class).single())
				.isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from activity where entity = 'person' and action = 'create' and after::text like '%cy@a.test%'")
				.query(Long.class).single()).isEqualTo(1);
	}

	@Test void invalidInputIsReportedBeforeAnUnknownManager() {
		var a = fx.org("A");
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "cy@a.test", "short", UUID.randomUUID())))
				.extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> people.create(a, new NewPerson("Cy", "cy@a.test", PW, UUID.randomUUID())))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
	}
}
