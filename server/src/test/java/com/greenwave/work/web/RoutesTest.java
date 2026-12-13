package com.greenwave.work.web;

import static com.greenwave.work.Fixtures.PW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.greenwave.work.Fixtures;
import com.greenwave.work.Logins;
import com.greenwave.work.WebTest;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.groups.Kind;
import com.greenwave.work.shared.Actor;
import com.greenwave.work.tree.Items;

import tools.jackson.databind.json.JsonMapper;

/** Every Task 7 route through MockMvc with real sessions: status codes, auth, organisation isolation. */
@Import(Fixtures.class)
class RoutesTest extends WebTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired Fixtures fx;
	@Autowired Groups groups;
	@Autowired Items items;

	/** Organisation B's ids, all valid, none usable from organisation A. */
	record Foreign(Actor admin, UUID person, UUID group, UUID item, UUID grant, UUID role) {
	}

	private Foreign foreign() {
		var admin = fx.org("B");
		var person = fx.person(admin, "Bo", "bo@b.test");
		var group = groups.create(admin, "B team", Kind.CUSTOM, null);
		var item = items.create(admin, "B unit", null, null);
		var grant = fx.grantPerson(admin, "Viewer", person.personId(), item);
		return new Foreign(admin, person.personId(), group, item, grant, fx.roleId(admin, "Viewer"));
	}

	private Cookie admin(Fixtures.AccessFixture f) throws Exception {
		return Logins.session(mvc, "ann@a.test", PW);
	}

	private Cookie cy() throws Exception {
		return Logins.session(mvc, "cy@a.test", PW);
	}

	private ResultActions call(MockHttpServletRequestBuilder b, Cookie session, Object body) throws Exception {
		var xsrf = Logins.csrf(mvc);
		b.cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue());
		if (session != null) {
			b.cookie(session);
		}
		if (body != null) {
			b.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : JSON.writeValueAsString(body));
		}
		return mvc.perform(b);
	}

	private ResultActions read(String url, Cookie session) throws Exception {
		return mvc.perform(get(url).cookie(session));
	}

	private UUID idOf(ResultActions r) throws Exception {
		return UUID.fromString(JSON.readTree(r.andReturn().getResponse().getContentAsString()).get("id").asString());
	}

	// ---------------------------------------------------------------- sessions and unknown routes

	@Test void everyRouteNeedsASession() throws Exception {
		var id = UUID.randomUUID();
		var routes = List.of(
				get("/api/people"), post("/api/people"), post("/api/people/" + id + "/deactivate"),
				get("/api/groups"), post("/api/groups"), post("/api/groups/" + id + "/members"),
				get("/api/items"), post("/api/items"),
				get("/api/grants"), post("/api/grants"), delete("/api/grants/" + id),
				get("/api/roles"), put("/api/roles/" + id));
		for (var route : routes) {
			call(route, null, "{}").andExpect(status().isUnauthorized());
		}
	}

	@Test void anUnknownApiRouteIsNotFoundWhenSignedInAndUnauthorisedWhenNot() throws Exception {
		fx.access();
		var cy = cy();
		read("/api/nothing-here", cy).andExpect(status().isNotFound());
		mvc.perform(get("/api/nothing-here")).andExpect(status().isUnauthorized());
	}

	@Test void aWriteWithoutTheSecurityTokenIsRefused() throws Exception {
		var f = fx.access();
		mvc.perform(post("/api/groups").cookie(admin(f)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"x\",\"kind\":\"CUSTOM\"}")).andExpect(status().isForbidden());
	}

	// ---------------------------------------------------------------- people

	@Test void peopleAreListedForAnyoneSignedInAndNeverShowSecrets() throws Exception {
		var f = fx.access();
		foreign();
		var body = read("/api/people", cy()).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[?(@.email=='bo@b.test')]").isEmpty())
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContainIgnoringCase("password").doesNotContain("argon2");
	}

	@Test void aPersonIsCreatedByAnAdmin() throws Exception {
		var f = fx.access();
		var created = call(post("/api/people"), admin(f),
				Map.of("name", "Di", "email", " DI@a.test ", "password", PW))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/people/")));
		var id = idOf(created);
		read("/api/people", admin(f)).andExpect(jsonPath("$[?(@.id=='" + id + "')].email").value("di@a.test"));
		Logins.session(mvc, "di@a.test", PW);
	}

	@Test void creatingAPersonNeedsOrgManageAndValidInput() throws Exception {
		var f = fx.access();
		var other = foreign();
		var cy = cy();
		var ok = Map.of("name", "Di", "email", "di@a.test", "password", PW);
		call(post("/api/people"), cy, ok).andExpect(status().isForbidden());
		var ann = admin(f);
		call(post("/api/people"), ann, Map.of("name", " ", "email", "di@a.test", "password", PW))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.title").value("INVALID"))
				.andExpect(jsonPath("$.errors[0].field").value("name"));
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "di@a.test", "password", "short"))
				.andExpect(status().isBadRequest());
		call(post("/api/people"), ann, Map.of("name", "x".repeat(201), "email", "di@a.test", "password", PW))
				.andExpect(status().isBadRequest());
		call(post("/api/people"), ann, "{not json").andExpect(status().isBadRequest());
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "cy@a.test", "password", PW))
				.andExpect(status().isConflict());
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "di@a.test", "password", PW,
				"managerId", other.person().toString())).andExpect(status().isNotFound());
	}

	@Test void aPersonIsDeactivatedAndTheirSessionEnds() throws Exception {
		var f = fx.access();
		var cy = cy();
		call(post("/api/people/" + f.cy().personId() + "/deactivate"), cy, null).andExpect(status().isForbidden());
		call(post("/api/people/" + f.cy().personId() + "/deactivate"), admin(f), null).andExpect(status().isNoContent());
		read("/api/me", cy).andExpect(status().isUnauthorized());
	}

	@Test void deactivatingNeedsAPersonOfThisOrganisationAndNeverTheLastAdmin() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		call(post("/api/people/" + other.person() + "/deactivate"), ann, null).andExpect(status().isNotFound());
		call(post("/api/people/" + UUID.randomUUID() + "/deactivate"), ann, null).andExpect(status().isNotFound());
		call(post("/api/people/" + f.admin().personId() + "/deactivate"), ann, null).andExpect(status().isConflict());
		read("/api/me", ann).andExpect(status().isOk());
	}

	// ---------------------------------------------------------------- groups

	@Test void groupsAreListedForAnyoneSignedIn() throws Exception {
		fx.access();
		foreign();
		read("/api/groups", cy()).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].name").value("Team"));
	}

	@Test void aGroupIsCreatedAndMembersAreAddedTwiceHarmlessly() throws Exception {
		var f = fx.access();
		var ann = admin(f);
		var created = call(post("/api/groups"), ann, Map.of("name", "Crew", "kind", "CUSTOM"))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/groups/")));
		var id = idOf(created);
		var add = Map.of("personId", f.cy().personId().toString());
		call(post("/api/groups/" + id + "/members"), ann, add).andExpect(status().isNoContent());
		call(post("/api/groups/" + id + "/members"), ann, add).andExpect(status().isNoContent());
		read("/api/groups", ann).andExpect(jsonPath("$[?(@.id=='" + id + "')].memberIds.length()").value(1));
	}

	@Test void groupWritesNeedOrgManageAndSensibleInput() throws Exception {
		var f = fx.access();
		var other = foreign();
		var cy = cy();
		var ann = admin(f);
		call(post("/api/groups"), cy, Map.of("name", "Crew", "kind", "CUSTOM")).andExpect(status().isForbidden());
		call(post("/api/groups/" + f.team() + "/members"), cy, Map.of("personId", f.cy().personId().toString()))
				.andExpect(status().isForbidden());
		call(post("/api/groups"), ann, Map.of("name", "Crew", "kind", "TEAM")).andExpect(status().isBadRequest());
		call(post("/api/groups"), ann, Map.of("name", "Crew", "kind", "NOPE")).andExpect(status().isBadRequest());
		call(post("/api/groups"), ann, Map.of("kind", "CUSTOM")).andExpect(status().isBadRequest());
		call(post("/api/groups"), ann, Map.of("name", "Team", "kind", "CUSTOM")).andExpect(status().isConflict());
		call(post("/api/groups"), ann, Map.of("name", "Crew", "kind", "TEAM", "leadId", other.person().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/groups/" + f.team() + "/members"), ann, "{}").andExpect(status().isBadRequest());
		call(post("/api/groups/" + other.group() + "/members"), ann, Map.of("personId", f.cy().personId().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/groups/" + f.team() + "/members"), ann, Map.of("personId", other.person().toString()))
				.andExpect(status().isNotFound());
	}

	@Test void onlyAnOrgManagerChangesMembership() throws Exception {
		var f = fx.access();
		var other = foreign();
		var di = fx.person(f.admin(), "Di", "di@a.test");
		fx.grantPerson(f.admin(), "Project Manager", di.personId(), null); // ACCESS_MANAGE, not ORG_MANAGE
		var add = Map.of("personId", di.personId().toString());
		var remove = "/api/groups/" + f.team() + "/members/" + f.cy().personId();
		for (var weak : List.of(cy(), Logins.session(mvc, "di@a.test", PW))) { // team lead; access manager
			call(post("/api/groups/" + f.team() + "/members"), weak, add).andExpect(status().isForbidden());
			call(delete(remove), weak, null).andExpect(status().isForbidden());
		}
		var ann = admin(f);
		call(post("/api/groups/" + f.team() + "/members"), ann, add).andExpect(status().isNoContent());
		call(delete(remove), ann, null).andExpect(status().isNoContent());
		call(delete("/api/groups/" + other.group() + "/members/" + f.cy().personId()), ann, null)
				.andExpect(status().isNotFound());
		call(delete("/api/groups/" + f.team() + "/members/" + other.person()), ann, null)
				.andExpect(status().isNotFound());
		call(delete(remove), null, null).andExpect(status().isUnauthorized());
	}

	// ---------------------------------------------------------------- items

	@Test void itemsAreFilteredByViewAndShowAncestorTitlesOnly() throws Exception {
		var f = fx.access();
		foreign();
		var cy = cy();
		read("/api/items", cy).andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(0)).andExpect(jsonPath("$.ancestors.length()").value(0));
		fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), f.project());
		read("/api/items", cy).andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(3))
				.andExpect(jsonPath("$.ancestors.length()").value(1))
				.andExpect(jsonPath("$.ancestors[0].title").value("Unit"))
				.andExpect(jsonPath("$.ancestors[0].id").value(f.unit().toString()))
				.andExpect(jsonPath("$.ancestors[0].ownerId").doesNotExist());
		read("/api/items", admin(f)).andExpect(jsonPath("$.items.length()").value(4))
				.andExpect(jsonPath("$.ancestors.length()").value(0));
	}

	@Test void aTopLevelItemNeedsOrgManage() throws Exception {
		var f = fx.access();
		call(post("/api/items"), admin(f), Map.of("title", "Plant", "ownerId", f.cy().personId().toString()))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/items/")));
		call(post("/api/items"), cy(), Map.of("title", "Plant")).andExpect(status().isForbidden());
	}

	@Test void aChildItemNeedsWorkCreateOnTheParent() throws Exception {
		var f = fx.access();
		var cy = cy();
		var child = Map.of("title", "Sub", "parentId", f.project().toString());
		call(post("/api/items"), cy, child).andExpect(status().isForbidden());
		fx.grantPerson(f.admin(), "Viewer", f.cy().personId(), f.project());
		call(post("/api/items"), cy, child).andExpect(status().isForbidden());
		fx.grantPerson(f.admin(), "Contributor", f.cy().personId(), f.project());
		call(post("/api/items"), cy, child).andExpect(status().isCreated());
		call(post("/api/items"), cy, Map.of("title", "Up", "parentId", f.unit().toString()))
				.andExpect(status().isForbidden());
	}

	@Test void itemInputIsValidatedAndOtherOrganisationsIdsAreNotFound() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		var cy = cy();
		call(post("/api/items"), ann, Map.of("title", " ")).andExpect(status().isBadRequest());
		call(post("/api/items"), ann, Map.of("title", "x".repeat(301))).andExpect(status().isBadRequest());
		call(post("/api/items"), ann, Map.of("title", "Sub", "parentId", other.item().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/items"), cy, Map.of("title", "Sub", "parentId", other.item().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/items"), ann, Map.of("title", "Sub", "ownerId", other.person().toString()))
				.andExpect(status().isNotFound());
	}

	// ---------------------------------------------------------------- grants

	@Test void grantsAreListedForAnAccessManagerOnly() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		read("/api/grants", ann).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].who").value("Ann")).andExpect(jsonPath("$[0].role").value("Admin"))
				.andExpect(jsonPath("$[0].givenBy").value("Ann"));
		read("/api/grants?itemId=" + f.project(), ann).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
		var cy = cy();
		read("/api/grants", cy).andExpect(status().isForbidden());
		read("/api/grants?itemId=" + f.project(), cy).andExpect(status().isForbidden());
		read("/api/grants?itemId=" + other.item(), ann).andExpect(status().isNotFound());
		read("/api/grants?itemId=" + other.item(), cy).andExpect(status().isNotFound());
		read("/api/grants?itemId=" + UUID.randomUUID(), ann).andExpect(status().isNotFound());
	}

	@Test void aGrantIsGivenListedAndRemoved() throws Exception {
		var f = fx.access();
		var ann = admin(f);
		var role = fx.roleId(f.admin(), "Contributor");
		var created = call(post("/api/grants"), ann, Map.of("roleId", role.toString(),
				"groupId", f.team().toString(), "itemId", f.project().toString()))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/grants/")));
		var id = idOf(created);
		read("/api/grants?itemId=" + f.project(), ann).andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].who").value("Team")).andExpect(jsonPath("$[0].role").value("Contributor"));
		read("/api/items", cy()).andExpect(jsonPath("$.items.length()").value(3));
		call(delete("/api/grants/" + id), ann, null).andExpect(status().isNoContent());
		call(delete("/api/grants/" + id), ann, null).andExpect(status().isNotFound());
	}

	@Test void grantInputIsValidatedAndOtherOrganisationsIdsAreNotFound() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		var role = fx.roleId(f.admin(), "Viewer").toString();
		var cyId = f.cy().personId().toString();
		call(post("/api/grants"), ann, Map.of("personId", cyId)).andExpect(status().isBadRequest());
		call(post("/api/grants"), ann, Map.of("roleId", role)).andExpect(status().isBadRequest());
		call(post("/api/grants"), ann, Map.of("roleId", role, "personId", cyId, "groupId", f.team().toString()))
				.andExpect(status().isBadRequest());
		call(post("/api/grants"), ann, Map.of("roleId", other.role().toString(), "personId", cyId))
				.andExpect(status().isNotFound());
		call(post("/api/grants"), ann, Map.of("roleId", role, "personId", other.person().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/grants"), ann, Map.of("roleId", role, "groupId", other.group().toString()))
				.andExpect(status().isNotFound());
		call(post("/api/grants"), ann, Map.of("roleId", role, "personId", cyId, "itemId", other.item().toString()))
				.andExpect(status().isNotFound());
		call(delete("/api/grants/" + other.grant()), ann, null).andExpect(status().isNotFound());
	}

	@Test void nobodyGrantsMoreThanTheyHold() throws Exception {
		var f = fx.access();
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		var cy = cy();
		var admin = fx.roleId(f.admin(), "Admin").toString();
		var contributor = fx.roleId(f.admin(), "Contributor").toString();
		var target = f.admin().personId().toString();
		call(post("/api/grants"), cy, Map.of("roleId", admin, "personId", target, "itemId", f.project().toString()))
				.andExpect(status().isForbidden());
		call(post("/api/grants"), cy, Map.of("roleId", contributor, "personId", target, "itemId", f.unit().toString()))
				.andExpect(status().isForbidden());
		call(post("/api/grants"), cy, Map.of("roleId", contributor, "personId", target))
				.andExpect(status().isForbidden());
		call(post("/api/grants"), cy, Map.of("roleId", contributor, "personId", target, "itemId", f.project().toString()))
				.andExpect(status().isCreated());
	}

	@Test void aGrantNeedsAccessManageToRemove() throws Exception {
		var f = fx.access();
		var grant = fx.grantPerson(f.admin(), "Viewer", f.admin().personId(), f.project());
		call(delete("/api/grants/" + grant), cy(), null).andExpect(status().isForbidden());
	}

	@Test void theLastAdminGrantCannotBeRemovedThroughTheApi() throws Exception {
		var f = fx.access();
		var ann = admin(f);
		var seed = read("/api/grants", ann).andReturn().getResponse().getContentAsString();
		var seedId = UUID.fromString(JSON.readTree(seed).get(0).get("id").asString());
		call(delete("/api/grants/" + seedId), ann, null).andExpect(status().isConflict())
				.andExpect(jsonPath("$.status").value(409));
		read("/api/grants", ann).andExpect(jsonPath("$.length()").value(1));
	}

	// ---------------------------------------------------------------- roles

	@Test void rolesAreListedForAnyoneSignedInFromTheirOwnOrganisationOnly() throws Exception {
		fx.access();
		foreign();
		read("/api/roles", cy()).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5))
				.andExpect(jsonPath("$[?(@.name=='Viewer')].permissions[0]").value("WORK_VIEW"));
	}

	@Test void aRoleIsEditedByAnOrgManagerOnly() throws Exception {
		var f = fx.access();
		var viewer = fx.roleId(f.admin(), "Viewer");
		call(put("/api/roles/" + viewer), admin(f), Map.of("permissions", List.of("WORK_VIEW", "REPORT_APPROVE")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(viewer.toString()))
				.andExpect(jsonPath("$.name").value("Viewer"))
				.andExpect(jsonPath("$.permissions.length()").value(2));
		fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
		call(put("/api/roles/" + viewer), cy(), Map.of("permissions", List.of("ORG_MANAGE")))
				.andExpect(status().isForbidden());
	}

	@Test void roleEditsAreValidatedAndOtherOrganisationsRolesAreNotFound() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		var viewer = fx.roleId(f.admin(), "Viewer");
		call(put("/api/roles/" + viewer), ann, Map.of("permissions", List.of())).andExpect(status().isBadRequest());
		call(put("/api/roles/" + viewer), ann, "{}").andExpect(status().isBadRequest());
		call(put("/api/roles/" + viewer), ann, Map.of("permissions", List.of("FLY"))).andExpect(status().isBadRequest());
		call(put("/api/roles/" + other.role()), ann, Map.of("permissions", List.of("WORK_VIEW")))
				.andExpect(status().isNotFound());
		call(put("/api/roles/" + UUID.randomUUID()), ann, Map.of("permissions", List.of("WORK_VIEW")))
				.andExpect(status().isNotFound());
	}

	@Test void theLastAdminRoleKeepsOrgManage() throws Exception {
		var f = fx.access();
		var adminRole = fx.roleId(f.admin(), "Admin");
		call(put("/api/roles/" + adminRole), admin(f), Map.of("permissions", List.of("WORK_VIEW")))
				.andExpect(status().isConflict());
	}

	// ---------------------------------------------------------------- request-error shapes and check order

	private void assertProblem(ResultActions r, int status, String title) throws Exception {
		r.andExpect(status().is(status)).andExpect(jsonPath("$.status").value(status))
				.andExpect(jsonPath("$.title").value(title)).andExpect(jsonPath("$.detail").isString())
				.andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("problem+json")));
	}

	@Test void aMalformedIdOrParameterIsABadRequestInTheErrorShape() throws Exception {
		var f = fx.access();
		var ann = admin(f);
		var bad = call(delete("/api/grants/not-a-uuid"), ann, null);
		assertProblem(bad, 400, "INVALID");
		bad.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("not-a-uuid"))));
		assertProblem(read("/api/grants?itemId=abc", ann), 400, "INVALID");
		assertProblem(call(post("/api/people/not-a-uuid/deactivate"), ann, null), 400, "INVALID");
	}

	@Test void aBodyWithTheWrongContentTypeIsUnsupportedMediaTypeInTheErrorShape() throws Exception {
		var f = fx.access();
		var xsrf = Logins.csrf(mvc);
		var r = mvc.perform(post("/api/people").cookie(xsrf, admin(f)).header("X-XSRF-TOKEN", xsrf.getValue())
				.contentType(MediaType.TEXT_PLAIN).content("hello"));
		assertProblem(r, 415, "INVALID");
	}

	@Test void aWrongMethodIsMethodNotAllowedInTheErrorShape() throws Exception {
		var f = fx.access();
		var r = call(put("/api/people"), admin(f), "{}");
		assertProblem(r, 405, "INVALID");
		r.andExpect(header().exists("Allow"));
	}

	@Test void inputIsValidatedBeforeTheManagerIsLookedUp() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "di@a.test", "password", "short",
				"managerId", other.person().toString())).andExpect(status().isBadRequest());
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "not-an-email", "password", PW,
				"managerId", UUID.randomUUID().toString())).andExpect(status().isBadRequest());
		call(post("/api/people"), cy(), Map.of("name", "Di", "email", "di@a.test", "password", PW,
				"managerId", other.person().toString())).andExpect(status().isForbidden());
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "cy@a.test", "password", PW,
				"managerId", UUID.randomUUID().toString())).andExpect(status().isNotFound());
		call(post("/api/people"), ann, Map.of("name", "Di", "email", "di@a.test", "password", PW,
				"managerId", f.cy().personId().toString())).andExpect(status().isCreated());
	}

	@Test void aChildItemChecksParentThenOwnerThenPermission() throws Exception {
		var f = fx.access();
		var other = foreign();
		var cy = cy(); // no access to the project yet
		var foreignOwner = other.person().toString();
		call(post("/api/items"), cy, Map.of("title", "S", "parentId", UUID.randomUUID().toString(),
				"ownerId", foreignOwner)).andExpect(status().isNotFound()); // parent first
		call(post("/api/items"), cy, Map.of("title", "S", "parentId", f.project().toString(),
				"ownerId", foreignOwner)).andExpect(status().isNotFound()); // then owner, before the 403
		call(post("/api/items"), cy, Map.of("title", "S", "parentId", f.project().toString(),
				"ownerId", UUID.randomUUID().toString())).andExpect(status().isNotFound());
		call(post("/api/items"), cy, Map.of("title", "S", "parentId", f.project().toString()))
				.andExpect(status().isForbidden());
		call(post("/api/items"), cy, Map.of("title", "Top", "ownerId", foreignOwner))
				.andExpect(status().isForbidden()); // top level: ORG_MANAGE first
	}

	@Test void removingTheLastAdminFromTheirGroupIsAConflictThroughTheApi() throws Exception {
		var f = fx.access(); // Cy is the only member of Team
		fx.grantGroup(f.admin(), "Admin", f.team(), null);
		var ann = admin(f);
		var list = JSON.readTree(read("/api/grants", ann).andReturn().getResponse().getContentAsString());
		for (var g : list) {
			if ("Ann".equals(g.get("who").asString())) {
				call(delete("/api/grants/" + g.get("id").asString()), ann, null).andExpect(status().isNoContent());
			}
		}
		var cy = cy();
		call(delete("/api/groups/" + f.team() + "/members/" + f.cy().personId()), cy, null)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
		read("/api/groups", cy).andExpect(jsonPath("$[?(@.id=='" + f.team() + "')].memberIds.length()").value(1));
	}

	@Test void removingAPersonWhoIsNotAMemberIsANoOp() throws Exception {
		var f = fx.access();
		var ann = admin(f);
		var path = "/api/groups/" + f.team() + "/members/" + f.admin().personId(); // Ann is not in Team
		call(delete(path), ann, null).andExpect(status().isNoContent());
		call(delete(path), ann, null).andExpect(status().isNoContent());
		read("/api/groups", ann).andExpect(jsonPath("$[?(@.id=='" + f.team() + "')].memberIds.length()").value(1));
	}

	@Test void aForeignIdGivesTheSameNotFoundBodyAsARandomId() throws Exception {
		var f = fx.access();
		var other = foreign();
		var ann = admin(f);
		assertThat(bodyOf(call(delete("/api/grants/" + other.grant()), ann, null)))
				.isEqualTo(bodyOf(call(delete("/api/grants/" + UUID.randomUUID()), ann, null)));
		assertThat(bodyOf(call(post("/api/people/" + other.person() + "/deactivate"), ann, null)))
				.isEqualTo(bodyOf(call(post("/api/people/" + UUID.randomUUID() + "/deactivate"), ann, null)));
		assertThat(bodyOf(call(delete("/api/groups/" + other.group() + "/members/" + f.cy().personId()), ann, null)))
				.isEqualTo(bodyOf(call(delete("/api/groups/" + UUID.randomUUID() + "/members/" + f.cy().personId()), ann, null)));
	}

	private String bodyOf(ResultActions r) throws Exception {
		r.andExpect(status().isNotFound());
		return r.andReturn().getResponse().getContentAsString();
	}
}
