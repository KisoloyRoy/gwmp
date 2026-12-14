package com.greenwave.work.tree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.greenwave.work.Fixtures;
import com.greenwave.work.IntegrationTest;
import com.greenwave.work.shared.Code;

@Import(Fixtures.class)
class ItemsTest extends IntegrationTest {

	@Autowired Fixtures fx;
	@Autowired Items items;
	@Autowired com.greenwave.work.people.People people;
	@Autowired JdbcClient jdbc;

	@Test void ancestorsRunToTheRootWithinOneOrganisation() {
		var a = fx.org("A"); var b = fx.org("B");
		var unit = items.create(a, "Unit", null, null);
		var project = items.create(a, "P", unit, null);
		var task = items.create(a, "T", project, null);
		assertThat(items.ancestorsAndSelf(a.orgId(), task)).containsExactly(task, project, unit);
		assertThatThrownBy(() -> items.create(b, "x", project, null)).extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void ancestorsAreEmptyForAnotherOrganisationsItem() {
		var a = fx.org("A"); var b = fx.org("B");
		var unit = items.create(a, "Unit", null, null);
		assertThat(items.ancestorsAndSelf(b.orgId(), unit)).isEmpty();
		assertThat(items.ancestorsAndSelf(a.orgId(), UUID.randomUUID())).isEmpty();
	}

	@Test void existsIsScopedToTheOrganisation() {
		var a = fx.org("A"); var b = fx.org("B");
		var unit = items.create(a, "Unit", null, null);
		assertThat(items.exists(a.orgId(), unit)).isTrue();
		assertThat(items.exists(b.orgId(), unit)).isFalse();
	}

	@Test void ownerIsOptionalAndMustBeInTheOrganisation() {
		var a = fx.org("A"); var b = fx.org("B");
		var none = items.create(a, "No owner", null, null);
		assertThat(items.ownerOf(a.orgId(), none)).isEmpty();
		var owned = items.create(a, "Owned", null, a.personId());
		assertThat(items.ownerOf(a.orgId(), owned)).contains(a.personId());
		assertThat(items.ownerOf(b.orgId(), owned)).isEmpty();
		assertThatThrownBy(() -> items.create(a, "Bad owner", null, b.personId()))
				.extracting("code").isEqualTo(Code.NOT_FOUND);
	}

	@Test void titleIsRequired() {
		var a = fx.org("A");
		assertThatThrownBy(() -> items.create(a, "  ", null, null)).extracting("code").isEqualTo(Code.INVALID);
	}

	@Test void allListsOnlyThisOrganisationsItemsInCreationOrder() {
		var a = fx.org("A"); var b = fx.org("B");
		var first = items.create(a, "First", null, null);
		var second = items.create(a, "Second", first, null);
		items.create(b, "Other", null, null);
		assertThat(items.all(a.orgId())).extracting(ItemView::id).containsExactly(first, second);
		assertThat(items.all(a.orgId())).extracting(ItemView::parentId).containsExactly(null, first);
	}

	@Test void creationIsLoggedInTheSameTransaction() {
		var a = fx.org("A");
		var id = items.create(a, "Logged", null, null);
		var n = jdbc.sql("select count(*) from activity where entity = 'item' and action = 'create' and entity_id = ? and actor_id = ?")
				.param(id).param(a.personId()).query(Long.class).single();
		assertThat(n).isEqualTo(1);
	}

	@Test void anInactiveOwnerIsInvalid() {
		var a = fx.org("A");
		var cy = fx.person(a, "Cy", "cy@a.test");
		people.deactivate(a, cy.personId());
		assertThatThrownBy(() -> items.create(a, "X", null, cy.personId())).extracting("code").isEqualTo(Code.INVALID);
		assertThatThrownBy(() -> items.create(a, "X", null, UUID.randomUUID())).extracting("code").isEqualTo(Code.NOT_FOUND);
	}
}
