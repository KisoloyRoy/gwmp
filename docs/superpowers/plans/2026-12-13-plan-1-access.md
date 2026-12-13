# Plan 1: Sign-in, Organisation, People and Access

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A person can sign in to their organisation, and an admin can manage people, teams, a place tree and who may do what in it.

**Architecture:** Modular monolith. Each package under the root is a Spring Modulith module; boundaries are checked by a test. Features added later call these core modules and never each other's tables. One method, `Access.can`, answers every permission question.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith 2.2, Spring Security, Spring Session JDBC, Spring Data JPA, Flyway, Bean Validation, PostgreSQL 16, Maven, JUnit 5 with Testcontainers; React with TypeScript, Vite and Vitest; Docker Compose.

**Spec:** `docs/superpowers/specs/2026-12-13-work-management-design.md` (export of the "Agreed design" tab; save it there before Task 1).

## Release 1 roadmap

| Plan | Delivers |
| --- | --- |
| **1 (this)** | Sign-in, organisation, people, access |
| 2 | Item types, workflows, work items, activity history |
| 3 | Work logs, daily report, challenge and decline; pilot |
| 4 | Team, weekly and monthly reports |
| 5 | Meetings and tickets |
| 6 | Planning and Gantt |

## Global Constraints

- Every table except `organisations` and the Spring Session tables has `org_id uuid not null`; every query filters by it.
- Permissions only add. There are no deny rules.
- A new person sees only their own work and their teams' projects.
- Nobody grants more than they hold.
- Permission checks run on the server through `Access`.
- Every change is written to the activity log in the same transaction.
- Sign-in is email and password; single sign-on comes later.
- Organisation time zone defaults to `Asia/Kolkata`.
- The app must run from one `docker compose up` on a customer's own server.
- Schema changes are Flyway migrations only; Hibernate runs with `ddl-auto=validate`.

## Review Focus

1. A valid id from another organisation is sent: answer 404, never data (Tasks 2, 6, 7).
2. A person is deactivated while signed in: the next request is refused (Task 3).
3. The last organisation admin is removed or deactivated: refused (Task 7).
4. A role is edited to add permissions after it was granted: only `org.manage` may edit roles (Task 7).
5. The same email is entered with different capitals or spaces: treated as one person (Task 2).

## Files

```
server/src/main/java/com/greenwave/work/
  WorkApplication.java
  shared/     Actor, AppException, ApiErrors
  activity/   ActivityLog
  people/     Organisations, People, DeactivationGuard
  auth/       SecurityConfig, SessionController, CurrentActor
  groups/     Groups
  tree/       Items
  access/     Access, Grants, Roles
  setup/      OrganisationSetup (creates an organisation with its first admin)
  web/        REST controllers that need access checks
server/src/main/resources/db/migration/   V1__*.sql ...
server/src/test/java/com/greenwave/work/  one test class per module, IntegrationTest, Fixtures
web/src/      main.tsx, api.ts, SignIn.tsx, AccessPage.tsx
docker-compose.yml  Dockerfile
```

Within a module, only the classes in its top package are public to others.

---

### Task 1: Skeleton, database, errors and module check

**Files:** Create `server/pom.xml` and `WorkApplication.java` (from start.spring.io with the stack above), `shared/{Actor,AppException,ApiErrors}.java`, `V1__organisations.sql`, `IntegrationTest.java`, `ModularityTest.java`, `DatabaseTest.java`, `docker-compose.yml` (PostgreSQL only).

**Interfaces — Produces:**
- `record Actor(UUID orgId, UUID personId)`
- `class AppException extends RuntimeException { AppException(Code code, String message) }`, `enum Code { INVALID, UNAUTHORISED, FORBIDDEN, NOT_FOUND, CONFLICT, TOO_MANY }`; `ApiErrors` maps them to 400, 401, 403, 404, 409, 429 as `ProblemDetail`.
- `shared` is declared an open module.
- `abstract class IntegrationTest`: `@SpringBootTest` with one PostgreSQL container (`@ServiceConnection`), tables emptied before each test.
- `organisations(id uuid pk, name text, time_zone text default 'Asia/Kolkata', features jsonb default '{}', created_at timestamptz)`

- [ ] **Step 1: Write the failing tests**
```java
class ModularityTest {
  @Test void modulesKeepTheirBoundaries() {
    ApplicationModules.of(WorkApplication.class).verify();
  }
}
class DatabaseTest extends IntegrationTest {
  @Autowired JdbcClient jdbc;
  @Test void organisationGetsTheDefaultTimeZone() {
    var zone = jdbc.sql("insert into organisations(name) values ('A') returning time_zone")
        .query(String.class).single();
    assertThat(zone).isEqualTo("Asia/Kolkata");
  }
}
```
- [ ] **Step 2:** `./mvnw -f server test` — expect FAIL (classes and table missing).
- [ ] **Step 3:** Implement the interfaces above.
- [ ] **Step 4:** `./mvnw -f server test` — expect PASS.
- [ ] **Step 5:** Commit `chore: server skeleton, migrations, errors`.

### Task 2: Organisations, people and activity log

**Files:** Create `activity/ActivityLog.java`, `people/{Organisations,People,DeactivationGuard}.java`, `V2__people.sql`, `PeopleTest.java`, `Fixtures.java`.

**Interfaces — Produces:**
- `ActivityLog.record(Actor actor, String entity, UUID entityId, String action, Object before, Object after)`
- `Organisations.create(String name): UUID`
- `People.create(Actor, NewPerson): UUID`, `record NewPerson(String name, String email, String password, UUID managerId)`
- `People.addFirst(UUID orgId, NewPerson): UUID` (used only by setup)
- `People.get(Actor, UUID): PersonView` (never carries the password hash); `People.deactivate(Actor, UUID)`
- `interface DeactivationGuard { void check(UUID orgId, UUID personId); }`, all beans run before deactivating.
- Passwords: `Argon2PasswordEncoder` (add BouncyCastle); at least 12 characters, else `INVALID`.
- `people(id, org_id, name, email unique, password_hash, manager_id, active)`, email stored trimmed and lower-cased. `activity(id, org_id, actor_id, entity, entity_id, action, before jsonb, after jsonb, at)`.
- `Fixtures.org(String name): Actor`, admin email `ann@<lower-case name>.test`, password `Fixtures.PW = "correct-horse-battery"`.

- [ ] **Step 1: Write the failing test**
```java
@Test void emailIsOneIdentity() {
  var a = fx.org("A");
  assertThatThrownBy(() -> people.create(a, new NewPerson("X", " ANN@A.test ", PW, null)))
      .extracting("code").isEqualTo(Code.CONFLICT);
}
@Test void anotherOrganisationCannotReadAPerson() {
  var a = fx.org("A"); var b = fx.org("B");
  assertThatThrownBy(() -> people.get(b, a.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
}
@Test void creationIsLoggedWithoutTheHash() {
  var a = fx.org("A");
  var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
  var after = jdbc.sql("select after::text from activity where entity_id = ?").param(id)
      .query(String.class).single();
  assertThat(after).doesNotContain("argon2");
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=PeopleTest` — expect FAIL.
- [ ] **Step 3:** Implement. Every write is `@Transactional` and records activity.
- [ ] **Step 4:** Run again — expect PASS.
- [ ] **Step 5:** Commit `feat: organisations, people, activity log`.

### Task 3: Sign-in and sessions

**Files:** Create `auth/{SecurityConfig,SessionController,CurrentActor,LoginAttempts,ActiveAccountFilter}.java`, `V3__sessions.sql`, `AuthTest.java`.

**Interfaces — Produces:**
- `POST /api/session {email,password}`, `DELETE /api/session`, `GET /api/me`
- `CurrentActor.require(): Actor`
- Spring Session JDBC, 12-hour timeout; cookie HttpOnly, Secure, SameSite=Lax; CSRF on, configured for a single-page app (`csrf.spa()`).
- `ActiveAccountFilter` ends the session and answers 401 if the person is no longer active.
- Five failed attempts for one email in 15 minutes give 429.

- [ ] **Step 1: Write the failing test** (`login(email, password)` is a helper doing `POST /api/session` with `.with(csrf())`)
```java
@Test void deactivationEndsAccessAtOnce() throws Exception {
  var a = fx.org("A");
  var id = people.create(a, new NewPerson("Cy", "cy@a.test", PW, null));
  var session = login("CY@a.test", PW).andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
  people.deactivate(a, id);
  mvc.perform(get("/api/me").cookie(session)).andExpect(status().isUnauthorized());
}
@Test void failuresLookAlikeThenLock() throws Exception {
  fx.org("A");
  var wrong = login("ann@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
  var unknown = login("nobody@a.test", "wrong-password-123").andReturn().getResponse().getContentAsString();
  assertThat(wrong).isEqualTo(unknown);
  for (int i = 0; i < 4; i++) login("ann@a.test", "wrong-password-123");
  login("ann@a.test", PW).andExpect(status().isTooManyRequests());
}
@Test void writingWithoutACsrfTokenIsRefused() throws Exception {
  mvc.perform(post("/api/session").contentType(APPLICATION_JSON).content("{}"))
      .andExpect(status().isForbidden());
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=AuthTest` — expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run again — expect PASS.
- [ ] **Step 5:** Commit `feat: password sign-in and sessions`.

### Task 4: Teams and groups

**Files:** Create `groups/Groups.java`, `V4__groups.sql`, `GroupsTest.java`.

**Interfaces — Produces:**
- `Groups.create(Actor, String name, Kind kind, UUID leadId): UUID`, `enum Kind { TEAM, CUSTOM }`; a team requires a lead.
- `Groups.addMember(Actor, UUID groupId, UUID personId)` (repeat is a no-op); `removeMember(...)`
- `Groups.of(Actor, UUID personId): List<UUID>`

- [ ] **Step 1: Write the failing test**
```java
@Test void teamNeedsALeadAndStaysInItsOrganisation() {
  var a = fx.org("A"); var b = fx.org("B");
  assertThatThrownBy(() -> groups.create(a, "T", TEAM, null)).extracting("code").isEqualTo(Code.INVALID);
  var g = groups.create(a, "T", TEAM, a.personId());
  groups.addMember(a, g, a.personId());
  groups.addMember(a, g, a.personId());
  assertThat(groups.of(a, a.personId())).containsExactly(g);
  assertThatThrownBy(() -> groups.addMember(a, g, b.personId())).extracting("code").isEqualTo(Code.NOT_FOUND);
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=GroupsTest` — expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run again — expect PASS.
- [ ] **Step 5:** Commit `feat: teams and custom groups`.

### Task 5: The place tree

Grants need somewhere to point. This is the smallest form of the work item; Plan 2 adds type, status and dates.

**Files:** Create `tree/Items.java`, `V5__work_items.sql`, `ItemsTest.java`.

**Interfaces — Produces:**
- `work_items(id, org_id, parent_id null, title, owner_id null)`
- `Items.create(Actor, String title, UUID parentId, UUID ownerId): UUID`
- `Items.ancestorsAndSelf(UUID orgId, UUID itemId): List<UUID>`: self first, root last (recursive native query; no stored path).

- [ ] **Step 1: Write the failing test**
```java
@Test void ancestorsRunToTheRootWithinOneOrganisation() {
  var a = fx.org("A"); var b = fx.org("B");
  var unit = items.create(a, "Unit", null, null);
  var project = items.create(a, "P", unit, null);
  var task = items.create(a, "T", project, null);
  assertThat(items.ancestorsAndSelf(a.orgId(), task)).containsExactly(task, project, unit);
  assertThatThrownBy(() -> items.create(b, "x", project, null)).extracting("code").isEqualTo(Code.NOT_FOUND);
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=ItemsTest` — expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run again — expect PASS.
- [ ] **Step 5:** Commit `feat: minimal work item tree`.

### Task 6: Roles, grants and `Access.can`

**Files:** Create `access/{Access,Permission,Roles}.java`, `setup/OrganisationSetup.java`, `V6__access.sql`, `AccessTest.java`.

**Interfaces — Consumes:** `Items.ancestorsAndSelf`, `Groups.of`, `Organisations.create`, `People.addFirst`. **Produces:**
- `enum Permission { WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, MONEY_VIEW, ACCESS_MANAGE, ORG_MANAGE }`
- `roles(id, org_id, name, permissions text[])`; `grants(id, org_id, role_id, person_id null, group_id null, item_id null)`, exactly one of person or group; `item_id` null means the whole organisation.
- `OrganisationSetup.create(String orgName, NewPerson admin): Actor` seeds: Admin (all seven); Project Manager (view, create, edit, approve, access manage); Team Lead (view, create, edit, approve); Contributor (view, create, edit); Viewer (view). It grants Admin organisation-wide. `Fixtures.org` now uses it.
- `Access.can(Actor, Permission, UUID itemId): boolean`; `Access.require(...)` throws `FORBIDDEN`.
- Rules: a grant covers its item and everything below; group grants apply to members; an item's owner has `WORK_VIEW` and `WORK_EDIT` on that item only; a null `itemId` is satisfied only by organisation-wide grants.

- [ ] **Step 1: Write the failing test**
```java
@Test void defaultIsNothingAndGroupGrantsFlowDown() {
  var f = fx.access(); // org A; unit > project > {task, other}; cy is in team
  assertThat(access.can(f.cy(), WORK_VIEW, f.project())).isFalse();
  jdbc.sql("update work_items set owner_id = ? where id = ?").params(f.cy().personId(), f.task()).update();
  assertThat(access.can(f.cy(), WORK_EDIT, f.task())).isTrue();
  assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isFalse();
  fx.grantGroup(f.admin(), "Contributor", f.team(), f.project());
  assertThat(access.can(f.cy(), WORK_VIEW, f.other())).isTrue();
  assertThat(access.can(f.cy(), WORK_VIEW, f.unit())).isFalse();
  assertThat(access.can(f.cy(), MONEY_VIEW, f.other())).isFalse();
}
@Test void anotherOrganisationsAdminGetsNothing() {
  var f = fx.access(); var b = fx.org("B");
  assertThat(access.can(b, WORK_VIEW, f.project())).isFalse();
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=AccessTest` — expect FAIL.
- [ ] **Step 3:** Implement. Add to `Fixtures`: `grantPerson` and `grantGroup` (direct inserts) and `access()`, returning `record AccessFixture(Actor admin, Actor cy, UUID team, UUID unit, UUID project, UUID task, UUID other)`.
- [ ] **Step 4:** `./mvnw -f server test` — expect all PASS, including `ModularityTest`.
- [ ] **Step 5:** Commit `feat: roles, grants and permission check`.

### Task 7: Managing access, and REST routes

**Files:** Create `access/{Grants,LastAdminGuard}.java`, `web/{PeopleController,GroupController,ItemController,AccessController}.java`, `GrantsTest.java`, `RoutesTest.java`.

**Interfaces — Produces:**
- `Grants.grant(Actor, NewGrant): UUID`, `record NewGrant(UUID roleId, UUID personId, UUID groupId, UUID itemId)`
- `Grants.revoke(Actor, UUID grantId)`; `Grants.list(Actor, UUID itemId): List<GrantView>`, `record GrantView(UUID id, String who, String role, String givenBy)`
- `Roles.update(Actor, UUID roleId, Set<Permission>)`
- `LastAdminGuard implements DeactivationGuard`
- Routes: `GET|POST /api/people`, `POST /api/people/{id}/deactivate`, `GET|POST /api/groups`, `POST /api/groups/{id}/members`, `GET|POST /api/items`, `GET|POST /api/grants`, `DELETE /api/grants/{id}`, `GET|PUT /api/roles`. Request records use Bean Validation.
- Rules: granting and revoking need `ACCESS_MANAGE` on the item and every permission in the role there. People, groups, roles and top-level items need `ORG_MANAGE`. A child item needs `WORK_CREATE` on the parent. `GET /api/items` returns viewable items plus the titles of their ancestors. The last organisation-wide `ORG_MANAGE` holder cannot be revoked or deactivated (`CONFLICT`).

- [ ] **Step 1: Write the failing tests**
```java
@Test void managerCannotExceedTheirOwnAccess() {
  var f = fx.access();
  fx.grantPerson(f.admin(), "Project Manager", f.cy().personId(), f.project());
  var to = f.admin().personId();
  grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Contributor"), to, null, f.project()));
  assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Admin"), to, null, f.project())))
      .extracting("code").isEqualTo(Code.FORBIDDEN);
  assertThatThrownBy(() -> grants.grant(f.cy(), new NewGrant(fx.roleId(f.admin(), "Viewer"), to, null, f.unit())))
      .extracting("code").isEqualTo(Code.FORBIDDEN);
  assertThatThrownBy(() -> roles.update(f.cy(), fx.roleId(f.admin(), "Viewer"), Set.of(ORG_MANAGE)))
      .extracting("code").isEqualTo(Code.FORBIDDEN);
}
@Test void theLastAdminStays() {
  var f = fx.access();
  var g = grants.list(f.admin(), null).getFirst();
  assertThatThrownBy(() -> grants.revoke(f.admin(), g.id())).extracting("code").isEqualTo(Code.CONFLICT);
  assertThatThrownBy(() -> people.deactivate(f.admin(), f.admin().personId())).extracting("code").isEqualTo(Code.CONFLICT);
}
@Test void routesNeedASession() throws Exception {
  mvc.perform(get("/api/people")).andExpect(status().isUnauthorized());
}
```
- [ ] **Step 2:** `./mvnw -f server test -Dtest=GrantsTest,RoutesTest` — expect FAIL.
- [ ] **Step 3:** Implement. Add `roleId(Actor, String name)` to `Fixtures`.
- [ ] **Step 4:** `./mvnw -f server test` — expect all PASS.
- [ ] **Step 5:** Commit `feat: access management and routes`.

### Task 8: Sign-in and Access screens

**Files:** Create `web/` with Vite (React + TypeScript), `src/{main.tsx,api.ts,SignIn.tsx,AccessPage.tsx,AccessPage.test.tsx,test-helpers.ts}`.

**Interfaces — Consumes:** Task 3 and 7 routes. **Produces:** `api.ts` sends the `XSRF-TOKEN` cookie value as `X-XSRF-TOKEN` on writes. `AccessPage({ itemId }: { itemId: string | null })`: table with columns Who, Role, Given by; an Add button with person-or-group and role pickers; Remove per row; server messages shown beside the action.

- [ ] **Step 1: Write the failing test**
```tsx
test('shows who has access and surfaces a refusal', async () => {
  mockApi({ 'GET /api/grants': [{ id: '1', who: 'Automation squad', role: 'Contributor', givenBy: 'Priya' }],
            'DELETE /api/grants/1': { status: 409, detail: 'The last admin cannot be removed' } });
  render(<AccessPage itemId={null} />);
  await screen.findByText('Automation squad');
  await userEvent.click(screen.getByRole('button', { name: 'Remove' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('last admin');
});
```
- [ ] **Step 2:** `npm --prefix web test` — expect FAIL.
- [ ] **Step 3:** Implement; `mockApi` lives in `test-helpers.ts`. Greenwave green `#2f7d32`, white, charcoal text, thin borders.
- [ ] **Step 4:** Run again — expect PASS.
- [ ] **Step 5:** Commit `feat: sign-in and access screens`.

### Task 9: Packaging and first admin

**Files:** Create `Dockerfile`, `setup/FirstAdminRunner.java`, `README.md`; modify `docker-compose.yml`.

**Interfaces — Consumes:** `OrganisationSetup.create`. **Produces:** at start, if no organisation exists and `ORG_NAME`, `ADMIN_NAME`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` are set, create them; otherwise do nothing.

- [ ] **Step 1:** Implement. The Dockerfile builds the web app, copies it into the server's `static/` resources and builds one jar.
- [ ] **Step 2:** `docker compose up -d --build` (variables in `.env`, which is git-ignored).
- [ ] **Step 3:** `curl -s -o /dev/null -w '%{http_code}' localhost:8080/api/me` — expect `401`. Sign in through HTTPS or on `localhost` and see the Access page.
- [ ] **Step 4:** `docker compose restart app` — expect no second organisation.
- [ ] **Step 5:** Commit `chore: container packaging and first admin`.
