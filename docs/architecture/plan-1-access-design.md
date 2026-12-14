# Plan 1 architecture: module contract for parallel implementation

Status: binding contract for Tasks 2-9 of `docs/superpowers/plans/2026-12-13-plan-1-access.md`.
Precedence: plan Global Constraints > ledger rulings (`.superpowers/sdd/2026-12-13-plan-1-access/progress.md`) > this document > `docs/api/plan-1-access-api.md` and `docs/db/plan-1-access-er.md`. Where this document decides something those drafts left "(proposed)", this document wins. Anything here that would touch a Global Constraint is listed in section 8 and is NOT decided.

Conventions used below:
- "Throws X" means `throw new AppException(Code.X, "<detail>")`. The detail text is user-facing (the SPA shows it).
- All Java is in `com.greenwave.work.<module>`. A module's public API is exactly the types in its top package. Implementation goes in `<module>.internal` (Task 2 already uses `people.internal`). Public service types are concrete Spring `@Service`/`@Component` classes, not interface + impl.
- Persistence for Tasks 3-7: `JdbcClient` only (no new JPA entities). Reason: recursive CTEs, `text[]` and `uuid` array parameters are simpler and `ddl-auto=validate` then has nothing new to validate. Task 2 keeps whatever it used.
- No JPA entities exist in the code, so `spring.jpa.hibernate.ddl-auto=validate` is nominal: it validates nothing. Flyway migrations are the only schema authority. The JPA dependency stays as is.
- Every UUID-taking lookup filters by `org_id`. An id that exists in another organisation behaves exactly like a missing id.

---

## 1. Modules, dependency graph and public signatures

### 1.1 Graph

```
level 0  shared   (OPEN module: Actor, AppException, Code, ApiErrors)
level 1  activity -> shared
level 2  people   -> activity, shared
level 3  auth     -> people, shared
         groups   -> people, activity, shared
         tree     -> people, activity, shared
level 4  access   -> tree, groups, people, activity, shared
level 5  setup    -> access, people, shared
level 6  web      -> access, groups, tree, people, auth, shared
```

Acyclicity proof: every edge goes from a higher level to a strictly lower level, so no path can return to its start. The two places where a lower module calls code in a higher one use the dependency-inversion pattern and therefore create no edge in the lower module:
- `people` defines `DeactivationGuard`; `access.LastAdminGuard` implements it. `people` only injects `List<DeactivationGuard>` (its own type). Edge: access -> people.
- `groups` defines `MembershipGuard`; `access.LastAdminGuard` implements it. Edge: access -> groups.

Forbidden edges (each would create a cycle or break the boundary): people -> anything above level 1; groups/tree -> access; tree <-> groups; auth -> access/groups/tree; anything -> web; anything -> setup (setup is called only by its own `FirstAdminRunner` and by test `Fixtures`). Nobody imports another module's `internal` package. `ModularityTest` (`ApplicationModules.of(WorkApplication.class).verify()`) must pass at the end of every task. Do not add `allowedDependencies` to `package-info.java` in Plan 1 (open-module interplay is unverified; the cycle check plus review is enough). Only `shared/package-info.java` exists; no task adds another.

### 1.2 Transaction rules (apply to every signature below)

- Every public method that writes is `@Transactional` (default REQUIRED) and writes its activity row inside that transaction.
- `ActivityLog.record(..)` is `@Transactional(propagation = MANDATORY)`: calling it outside a transaction fails loudly. This is how "same transaction" is enforced.
- Guards (`DeactivationGuard`, `MembershipGuard`) run inside the caller's transaction, after the target is resolved and before the row changes.
- Read methods need no annotation; they join a caller's transaction if one exists. `Access.can` must work both inside and outside a transaction.

### 1.3 activity (Task 2)

```java
package com.greenwave.work.activity;
@Service public class ActivityLog {
  /** A change made by a signed-in person. actor must be non-null. */
  @Transactional(propagation = MANDATORY)
  public void record(Actor actor, String entity, UUID entityId, String action, Object before, Object after);
  /** A system change with no person (organisation setup, first admin). actor_id is stored null. */
  @Transactional(propagation = MANDATORY)
  public void record(UUID orgId, String entity, UUID entityId, String action, Object before, Object after);
}
```
`before`/`after` may be null; non-null values are serialised with the Boot-provided Jackson mapper (Jackson 3 in Boot 4: inject the mapper bean the context offers, do not `new` one) and inserted with `cast(:json as jsonb)`. Throws nothing domain-specific.

### 1.4 people (Task 2, plus additions marked)

```java
package com.greenwave.work.people;
public record NewPerson(String name, String email, String password, UUID managerId) {}
public record PersonView(UUID id, String name, String email, UUID managerId, boolean active) {}
public interface DeactivationGuard { void check(UUID orgId, UUID personId); }   // throws AppException to refuse

@Service public class Organisations {
  @Transactional public UUID create(String name);      // INVALID if blank; logs entity "organisation" via system overload
}
@Service public class People {
  @Transactional public UUID create(Actor actor, NewPerson p);
  @Transactional public UUID createUnderManager(Actor actor, NewPerson p); // same validation, NOT_FOUND if managerId missing/foreign (REST route)
  @Transactional public UUID addFirst(UUID orgId, NewPerson p);      // setup only; system-overload activity
  public PersonView get(Actor actor, UUID personId);                 // NOT_FOUND if absent or other org; returns inactive people too
  @Transactional public void deactivate(Actor actor, UUID personId);
  // --- required by Task 3 (gate: must exist before Tasks 3/4/5 fork) ---
  public Optional<Actor> authenticate(String email, String rawPassword);
  public boolean isActive(UUID orgId, UUID personId);                // false if absent/other org
  // --- added by Task 7 (sequential, no conflict) ---
  public List<PersonView> list(Actor actor);                         // org's people, active first then by name
  public Map<UUID, String> names(UUID orgId, Collection<UUID> ids);  // missing ids omitted
  public Set<UUID> activeAmong(UUID orgId, Collection<UUID> ids);    // subset that exists in org and is active
}
```
Rules for `create`/`addFirst`, in this order: name blank -> INVALID; email normalised `strip().toLowerCase(Locale.ROOT)`, blank or no `@` -> INVALID; password null or `< 12` chars -> INVALID; `managerId` given and not in org -> NOT_FOUND; email taken in any organisation -> CONFLICT ("A person with this email already exists"); insert active with Argon2 hash; activity.
`deactivate` order: resolve in org (NOT_FOUND) -> already inactive: return, no log, no guards -> run every `DeactivationGuard` bean -> set `active=false` -> activity.
Hashing and verifying happen outside database transactions (except first-admin setup), so a wait for a hashing slot never holds a connection.

`authenticate`: normalise email; look up by email (the one query without an org filter, see section 8); if absent run `encoder.matches(raw, DUMMY_HASH)` (DUMMY_HASH encoded once at startup) and return empty; if inactive still run `matches` and return empty; otherwise return `Actor(orgId, id)` iff the hash matches. The password hash never leaves the `people` module. If Task 2 shipped a `Credentials` lookup instead, the controller adds `authenticate` on top of it inside `people` before forking Task 3; `auth` must not receive a hash.

### 1.5 auth (Task 3)

```java
package com.greenwave.work.auth;
@Component public class CurrentActor {
  public Actor require();          // UNAUTHORISED if no signed-in principal
  public Optional<Actor> current();
}
@Component public class LoginAttempts {   // public only so test base can reset it
  public boolean locked(String normalisedEmail);
  public void failed(String normalisedEmail);
  public void succeeded(String normalisedEmail);
  public void reset();                    // tests only
}
// SecurityConfig, SessionController, ActiveAccountFilter: public classes but not called by other modules.
// auth.internal.SignedIn(UUID orgId, UUID personId) implements Serializable  -- the session principal.
```
Why `SignedIn` and not `Actor` as principal: Spring Session JDBC Java-serialises attributes and `shared.Actor` is not `Serializable`; changing `shared` from a parallel branch would conflict.

### 1.6 groups (Task 4)

```java
package com.greenwave.work.groups;
public enum Kind { TEAM, CUSTOM }
public record GroupView(UUID id, String name, Kind kind, UUID leadId, List<UUID> memberIds) {}
public interface MembershipGuard { void beforeRemove(UUID orgId, UUID groupId, UUID personId); }

@Service public class Groups {
  @Transactional public UUID create(Actor actor, String name, Kind kind, UUID leadId);
  @Transactional public void addMember(Actor actor, UUID groupId, UUID personId);
  @Transactional public void removeMember(Actor actor, UUID groupId, UUID personId);
  public List<UUID> of(Actor actor, UUID personId);                       // group ids the person is a member of, in actor's org; empty if none/unknown
  public GroupView get(Actor actor, UUID groupId);                        // NOT_FOUND
  public List<GroupView> list(Actor actor);                               // ordered by name
  public Set<UUID> members(UUID orgId, Collection<UUID> groupIds);        // union of members; empty input -> empty set
  public Map<UUID, String> names(UUID orgId, Collection<UUID> groupIds);
}
```
`create` order: name blank -> INVALID; kind null -> INVALID; TEAM and leadId null -> INVALID ("A team needs a lead"); leadId given -> `people.get(actor, leadId)` (NOT_FOUND); name taken in org -> CONFLICT; insert; activity. The lead is NOT added as a member automatically (decision: keeps `of` = membership rows only; see 8).
`addMember` order: group in org (NOT_FOUND) -> `people.get(actor, personId)` (NOT_FOUND) -> `insert ... on conflict do nothing`; activity only if a row was inserted.
`removeMember` order: group in org (NOT_FOUND) -> person in org via `people.get` (NOT_FOUND) -> not a member: return -> run every `MembershipGuard` bean -> delete -> activity.

### 1.7 tree (Task 5)

```java
package com.greenwave.work.tree;
public record ItemView(UUID id, UUID parentId, String title, UUID ownerId) {}
@Service public class Items {
  @Transactional public UUID create(Actor actor, String title, UUID parentId, UUID ownerId);
  public List<UUID> ancestorsAndSelf(UUID orgId, UUID itemId);   // self first, root last; EMPTY if item absent or in another org (never throws)
  public Optional<UUID> ownerOf(UUID orgId, UUID itemId);         // empty if no owner, absent, or other org
  public boolean exists(UUID orgId, UUID itemId);
  public List<ItemView> all(UUID orgId);                          // whole org tree, ordered by created_at, id
}
```
`create` order: title blank -> INVALID; parentId given and not in org -> NOT_FOUND; ownerId given -> `people.get(actor, ownerId)` (NOT_FOUND); insert; activity. `Items` never checks permissions (it cannot depend on `access`); `web` does.

### 1.8 access (Task 6 creates Access, Permission, Roles, seeds; Task 7 adds the rest)

```java
package com.greenwave.work.access;
public enum Permission { WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, MONEY_VIEW, ACCESS_MANAGE, ORG_MANAGE }
public record RoleView(UUID id, String name, Set<Permission> permissions) {}
public record NewGrant(UUID roleId, UUID personId, UUID groupId, UUID itemId) {}
public record GrantView(UUID id, String who, String role, String givenBy) {}

@Service public class Access {                                        // Task 6
  public boolean can(Actor actor, Permission permission, UUID itemId);
  public void require(Actor actor, Permission permission, UUID itemId); // NOT_FOUND if itemId!=null and not in actor's org; else FORBIDDEN if !can
}
@Service public class Roles {
  @Transactional public Map<String, UUID> seedDefaults(UUID orgId);    // Task 6, setup only; system-overload activity per role
  public List<RoleView> list(Actor actor);                             // Task 7
  @Transactional public RoleView update(Actor actor, UUID roleId, Set<Permission> permissions); // Task 7
}
@Service public class Grants {
  @Transactional public UUID seedFirstAdmin(UUID orgId, UUID adminRoleId, UUID personId); // Task 6, setup only
  @Transactional public UUID grant(Actor actor, NewGrant g);           // Task 7
  @Transactional public void revoke(Actor actor, UUID grantId);        // Task 7
  public List<GrantView> list(Actor actor, UUID itemId);               // Task 7; itemId null = organisation-wide grants
}
@Component public class LastAdminGuard implements DeactivationGuard, MembershipGuard { ... }  // Task 7
```

### 1.9 setup (Task 6; runner Task 9)

```java
package com.greenwave.work.setup;
@Service public class OrganisationSetup {
  @Transactional public Actor create(String orgName, NewPerson admin);
  // orgId = organisations.create(orgName); personId = people.addFirst(orgId, admin);
  // roles = roles.seedDefaults(orgId); grants.seedFirstAdmin(orgId, roles.get("Admin"), personId);
  // return new Actor(orgId, personId). CONFLICT from addFirst if the email exists.
}
```
Seed role names are exact strings: `Admin`, `Project Manager`, `Team Lead`, `Contributor`, `Viewer` with the permission sets in the plan.

### 1.10 What parallel tasks may rely on

| Task | May rely on (must exist after Task 2 merge) | Must NOT rely on |
| --- | --- | --- |
| 3 auth | `People.authenticate`, `People.isActive`, `People.get`, `People.create`, `People.deactivate`, `Fixtures.org`, `Fixtures.PW`, `IntegrationTest` | anything in groups/tree/access/setup; `People.list/names/activeAmong`; `OrganisationSetup` |
| 4 groups | `People.get`, `ActivityLog.record(Actor,..)`, `Fixtures.org` | auth, tree, access; the system overload; `People.list/names/activeAmong` |
| 5 tree | `People.get`, `ActivityLog.record(Actor,..)`, `Fixtures.org` | auth, groups, access |
| 8 web UI | the HTTP contract in section 4 and `docs/api/plan-1-access-api.md` as amended here | any server file |

Gate before forking 3/4/5: the controller confirms the merged Task 2 exposes every "Task 2" and "required by Task 3" signature in 1.3-1.4 (names, parameter order, return types). If Task 2 differs, fix Task 2 first, not the forks.

---

## 2. Migrations (final names)

| File | Task | Tables |
| --- | --- | --- |
| `V1__organisations.sql` | 1 (built) | organisations |
| `V2__people.sql` | 2 | people, activity |
| `V3__sessions.sql` | 3 | spring_session, spring_session_attributes |
| `V4__groups.sql` | 4 | groups, group_members |
| `V5__work_items.sql` | 5 | work_items |
| `V6__access.sql` | 6 | roles, grants |

Each parallel task owns exactly one version number, so no collision; Flyway applies them in order on every fresh test container after merge. No task edits a migration another task owns; later changes are new versions (V7+).

Quoting rule: in PostgreSQL 16 `GROUP` is reserved but `GROUPS` is non-reserved, so `groups` is used unquoted everywhere. Task 4 verifies by running V4 and a `select ... from groups` against the Testcontainers PostgreSQL 16; if either fails, stop and report (fallback name `people_groups`, which would require amending this document). `before`, `after`, `at` are non-reserved in PostgreSQL and are used unquoted.

V3: copy `org/springframework/session/jdbc/schema-postgresql.sql` from the `spring-session-jdbc` jar on the classpath verbatim (unquoted upper-case names become `spring_session`, `spring_session_attributes`). `initialize-schema: never` stays.

V4:
```sql
create table groups (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    name       text not null,
    kind       text not null check (kind in ('TEAM', 'CUSTOM')),
    lead_id    uuid references people(id),
    created_at timestamptz not null default now(),
    constraint groups_team_has_lead check (kind <> 'TEAM' or lead_id is not null),
    constraint groups_org_name_uk unique (org_id, name)
);
create table group_members (
    org_id    uuid not null references organisations(id),
    group_id  uuid not null references groups(id) on delete cascade,
    person_id uuid not null references people(id),
    primary key (group_id, person_id)
);
create index group_members_person_idx on group_members (org_id, person_id);
```

V5:
```sql
create table work_items (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    parent_id  uuid references work_items(id),
    title      text not null,
    owner_id   uuid references people(id),
    created_at timestamptz not null default now(),
    constraint work_items_not_own_parent check (parent_id is null or parent_id <> id)
);
create index work_items_parent_idx on work_items (org_id, parent_id);
create index work_items_owner_idx  on work_items (org_id, owner_id);
```

V6:
```sql
create table roles (
    id          uuid primary key default gen_random_uuid(),
    org_id      uuid not null references organisations(id),
    name        text not null,
    permissions text[] not null default '{}',
    constraint roles_org_name_uk unique (org_id, name),
    constraint roles_known_permissions check (permissions <@ array['WORK_VIEW','WORK_CREATE','WORK_EDIT',
        'REPORT_APPROVE','MONEY_VIEW','ACCESS_MANAGE','ORG_MANAGE']::text[])
);
create table grants (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    role_id    uuid not null references roles(id),
    person_id  uuid references people(id),
    group_id   uuid references groups(id),
    item_id    uuid references work_items(id),
    given_by   uuid not null references people(id),
    created_at timestamptz not null default now(),
    constraint grants_one_subject check ((person_id is null) <> (group_id is null)),
    constraint grants_no_duplicate unique nulls not distinct (org_id, role_id, person_id, group_id, item_id)
);
create index grants_person_idx on grants (org_id, person_id);
create index grants_group_idx  on grants (org_id, group_id);
create index grants_item_idx   on grants (org_id, item_id);
```
Cross-module foreign keys are deliberate: the module rule is about code reaching tables, not about referential integrity. `created_at` columns are added (beyond the plan's column lists) only for stable ordering (`Items.all`, `Grants.list().getFirst()`).

Array binding (driver-independent, no dynamic SQL): pass UUID lists and permission sets as one comma-joined `String` and expand in SQL with `cast(string_to_array(:csv, ',') as uuid[])` (or `string_to_array(:csv, ',')` for `text[]`). An empty string yields an empty array. Read `permissions` with `array_to_string(permissions, ',')` and split.

---

## 3. Access algorithm and escalation rules

### 3.1 `Access.can(actor, p, itemId)`

```java
boolean can(Actor a, Permission p, UUID itemId) {
  if (a == null) return false;
  List<UUID> scope = List.of();
  if (itemId != null) {
    scope = items.ancestorsAndSelf(a.orgId(), itemId);          // [self, parent, ..., root]
    if (scope.isEmpty()) return false;                          // unknown or another org's item
    if ((p == WORK_VIEW || p == WORK_EDIT)
        && items.ownerOf(a.orgId(), itemId).filter(a.personId()::equals).isPresent())
      return true;                                              // owner rule: this item only, never descendants
  }
  List<UUID> groupIds = groups.of(a, a.personId());
  return jdbc.sql("""
      select exists (
        select 1 from grants g join roles r on r.id = g.role_id and r.org_id = g.org_id
         where g.org_id = :org
           and (g.person_id = :person
                or g.group_id = any(cast(string_to_array(:groups, ',') as uuid[])))
           and (g.item_id is null
                or g.item_id = any(cast(string_to_array(:scope, ',') as uuid[])))
           and :perm = any(r.permissions))""")
    .param("org", a.orgId()).param("person", a.personId())
    .param("groups", csv(groupIds)).param("scope", csv(scope)).param("perm", p.name())
    .query(Boolean.class).single();
}
```
- Null `itemId`: `scope` is empty, so only `item_id is null` (organisation-wide) grants match.
- Cross-org: the item lookup is org-filtered (empty scope -> false) and the grant query is org-filtered, so another organisation's admin gets nothing.
- Ancestors CTE (tree-owned), with a depth cap of 64 as a cycle backstop:
```sql
with recursive up(id, parent_id, depth) as (
  select id, parent_id, 0 from work_items where id = :item and org_id = :org
  union all
  select w.id, w.parent_id, up.depth + 1 from work_items w join up on w.id = up.parent_id
   where w.org_id = :org and up.depth < 64)
select id from up order by depth
```
Performance: at most four small indexed queries per check (ancestors, owner, memberships, grants exists). That is fine for Plan 1; no caching (a cache would delay revocation and deactivation). `GET /api/items` calls `can` once per item; acceptable for Plan 1 tree sizes (risk 8.9).

`require(a, p, itemId)`: if `itemId != null && !items.exists(a.orgId(), itemId)` throw NOT_FOUND ("Item not found"); if `!can(..)` throw FORBIDDEN ("You do not have permission to do this").

### 3.2 Universal ordering rule (prevents 404/403/409 conflicts)

1. INVALID: shape of the input (missing/both/blank), checked before any lookup.
2. Organisation-level permission (no item involved, e.g. `ORG_MANAGE` for people/groups/roles): FORBIDDEN. Checked before resolving ids, so a non-admin learns nothing about which ids exist.
3. NOT_FOUND: every referenced id resolved in the actor's org (role, person, group, item, grant).
4. Item-scoped permission (`ACCESS_MANAGE`, role permissions, `WORK_CREATE` on parent): FORBIDDEN.
5. CONFLICT: business invariants (duplicate email/name, last admin).
6. Write + activity.

### 3.3 `Grants.grant(actor, g)`
1. `roleId == null` or not exactly one of `personId`/`groupId` -> INVALID ("Give the role to one person or one group").
2. `itemId != null && !items.exists(org, itemId)` -> NOT_FOUND.
3. Role in org -> else NOT_FOUND.
4. Person: `people.get(actor, personId)` (NOT_FOUND); inactive -> INVALID ("This person is not active"). Group: `groups.get(actor, groupId)` (NOT_FOUND).
5. `!access.can(actor, ACCESS_MANAGE, itemId)` -> FORBIDDEN.
6. Every permission in the role must be in `access.grantedAt(actor, itemId)` -> FORBIDDEN ("You cannot give permissions you do not hold"). Uses grants only, never the owner rule, because grants flow down to descendants while ownership covers one item only. Checked at the grant's own item, so holding a role on a project does not allow granting at its unit.
7. Identical grant (same role, subject, item) exists -> return its id; no new row, no activity (idempotent).
8. Insert with `given_by = actor.personId()`; activity `grant/create`.

### 3.4 `Grants.revoke(actor, grantId)`
1. Grant in org -> else NOT_FOUND (also for an already removed grant).
2. `!can(actor, ACCESS_MANAGE, grant.itemId)` -> FORBIDDEN.
3. Every permission in the grant's role must be in `access.grantedAt(actor, grant.itemId)` -> FORBIDDEN (plan rule: "granting and revoking need ... every permission in the role there", grants only).
4. `lastAdminGuard.beforeRevoke(org, grantId)` -> CONFLICT ("The last admin cannot be removed").
5. Delete; activity `grant/revoke` with `before` = the grant.

### 3.5 `Grants.list(actor, itemId)`
`itemId != null && !exists` -> NOT_FOUND; `!can(actor, ACCESS_MANAGE, itemId)` -> FORBIDDEN; return grants with exactly that `item_id` (or `item_id is null` when null), not inherited ones, ordered `created_at, id`. `who` = `people.names` or `groups.names`, `role` = role name, `givenBy` = `people.names`.

### 3.6 `Roles.update(actor, roleId, permissions)`
1. `permissions == null || permissions.isEmpty()` -> INVALID.
2. `!can(actor, ORG_MANAGE, null)` -> FORBIDDEN (only organisation-wide `ORG_MANAGE` edits roles).
3. Role in org -> else NOT_FOUND.
4. Every permission being added (new minus old) must be in `access.grantedAt(actor, null)` -> else FORBIDDEN (nobody grants more than they hold).
5. If `ORG_MANAGE` is being removed: `lastAdminGuard.beforeRoleChange(org, roleId)` -> CONFLICT.
6. Update; activity `role/update` with before/after sets (sorted names).
`Roles.list(actor)`: any signed-in actor, own org, ordered by name.

### 3.7 Who is an organisation admin; `LastAdmins` & `LastAdminGuard`
Admin = an active person P in the org such that some grant g has `g.item_id is null`, role containing `ORG_MANAGE`, and (`g.person_id = P` or P is a member of `g.group_id`). Item-scoped `ORG_MANAGE` grants do not count (and `can(.., ORG_MANAGE, null)` ignores them too). (`LastAdmins` holds the package-private lock/check methods injected by `Grants` and `Roles`, and `LastAdminGuard` delegates to it so tests can mock the guard interfaces.)

```java
Set<UUID> admins(UUID org, Exclude ex) {
  // rows: org-wide grants whose role has ORG_MANAGE, minus ex.grantId, minus grants of ex.roleId
  // holders = direct person_ids ∪ groups.members(org, groupIds)
  // minus ex.personId; minus ex.(groupId,personId) membership contribution (recompute that group's members without the person)
  // return people.activeAmong(org, holders)
}
```
Every guard entry point first runs `select pg_advisory_xact_lock(hashtextextended(cast(:org as text), 0))` (executed as a query, result ignored) so two concurrent removals in one org serialise; the lock is released at commit. Each refuses only if the thing being removed currently contributes an admin and `admins(after)` is empty:
- `check(orgId, personId)` (deactivation): person ∈ admins(none) and admins(exclude person) empty -> CONFLICT "The last admin cannot be deactivated".
- `beforeRemove(orgId, groupId, personId)` (membership): -> CONFLICT "The last admin cannot be removed".
- `beforeRevoke(orgId, grantId)` (package-private): -> CONFLICT "The last admin cannot be removed".
- `beforeRoleChange(orgId, roleId)` (package-private): -> CONFLICT "The last admin cannot be removed".

### 3.8 Web controller rules (Task 7)
`CurrentActor.require()` first in every handler. People/groups/top-level items/role edit: `access.require(actor, ORG_MANAGE, null)` before calling the module. Child item: `access.require(actor, WORK_CREATE, parentId)` (gives NOT_FOUND for a foreign parent, then FORBIDDEN). Grants and roles enforce internally; controllers only translate. Reads: `GET /api/people`, `/api/groups`, `/api/roles` are open to any signed-in person of the org (picker data; see 8.4); `GET /api/grants` per 3.5; `GET /api/items` = `items.all(org)` filtered by `can(WORK_VIEW)`, ancestors built in memory from the same list. Create -> `201` with `{ "id": ... }` and `Location`; no-body writes -> `204`; `PUT /api/roles/{id}` -> `200` `RoleView`. Task 7 adds to `shared/ApiErrors` handlers for `MethodArgumentNotValidException` and `HttpMessageNotReadableException` -> 400 ProblemDetail (only Task 7 edits `ApiErrors`). Note: `ApiErrors` titles are the code name (e.g. `"CONFLICT"`), not `"Conflict"` as the API draft shows; clients use `status` and `detail` only.

---

## 4. Authentication, session and CSRF (Task 3)

### 4.1 Filter chain (`auth/SecurityConfig`)
```java
@Bean SecurityContextRepository securityContextRepository() { return new HttpSessionSecurityContextRepository(); }
@Bean SecurityFilterChain api(HttpSecurity http, People people, SecurityContextRepository repo) {
  http.csrf(c -> c.spa())
      .securityContext(c -> c.securityContextRepository(repo))
      .authorizeHttpRequests(a -> a
          .requestMatchers(HttpMethod.POST, "/api/session").permitAll()
          .requestMatchers(HttpMethod.DELETE, "/api/session").permitAll()
          .requestMatchers(HttpMethod.GET, "/api/csrf").permitAll()
          .requestMatchers("/api/**").authenticated()
          .requestMatchers("/", "/index.html", "/assets/**", "/favicon.ico").permitAll()
          .anyRequest().denyAll())                         // no SPA fallback in Plan 1
      .exceptionHandling(e -> e
          .authenticationEntryPoint(problem(401, "Sign in required"))
          .accessDeniedHandler(problem(403, "Missing or invalid security token")))
      .addFilterBefore(new ActiveAccountFilter(people), AuthorizationFilter.class)
      .formLogin(f -> f.disable()).httpBasic(b -> b.disable()).logout(l -> l.disable())
      .requestCache(r -> r.disable());
  return http.build();
}
```
`ActiveAccountFilter` is a plain `OncePerRequestFilter` constructed here, NOT a `@Component`/`@Bean` (Boot would also register it as a servlet filter). Behaviour: if the authentication principal is `SignedIn s` and `!people.isActive(s.orgId(), s.personId())`: invalidate the HTTP session, clear the `SecurityContextHolder`; then if the request is `POST` or `DELETE /api/session` continue the chain as anonymous, otherwise write 401 ProblemDetail ("Sign in required") and stop. One PK query per authenticated request.
Problem bodies from the entry point, access-denied handler and filter are written with the Boot Jackson mapper as `application/problem+json` using `ProblemDetail.forStatusAndDetail`, title set like `ApiErrors` (code name).

### 4.2 CSRF flow
`csrf.spa()` stores the token in a JS-readable `XSRF-TOKEN` cookie and accepts it raw in header `X-XSRF-TOKEN`. To avoid depending on whether `spa()` eagerly writes the cookie, Task 3 adds `GET /api/csrf` (permitAll) taking a `CsrfToken` argument and calling `token.getToken()`, which forces the cookie; it returns `204`. The SPA (Task 8 `api.ts`) calls `GET /api/csrf` once at start-up and again after sign-in/sign-out, before any write. The token is not rotated at sign-in (cookie-bound, not session-bound; acceptable, see 8.8). CSRF failures are `403` with the ProblemDetail above.

### 4.3 Sign-in (`POST /api/session`)
Body `{email, password}`. Order:
1. Missing/blank email or password -> 400 INVALID (not counted as a failure).
2. `key = email.strip().toLowerCase(Locale.ROOT)`; `loginAttempts.locked(key)` -> 429 "Too many sign-in attempts. Try again later" (locked attempts are not counted).
3. `people.authenticate(email, password)`; empty -> `loginAttempts.failed(key)`, 401 "Email or password is wrong". Unknown email, wrong password and inactive person produce byte-identical bodies (same detail, same `instance`), and all three pay one Argon2 verification (dummy hash for unknown).
4. Success -> `loginAttempts.succeeded(key)` (clears the key); `request.getSession(true)` then `request.changeSessionId()` (fixation); build `UsernamePasswordAuthenticationToken.authenticated(new SignedIn(orgId, personId), null, List.of())`; set a new `SecurityContext`, `securityContextRepository.saveContext(ctx, req, res)`; respond `200` with the `MeView`.
`LoginAttempts`: in memory (ruling), `ConcurrentHashMap<String, Deque<Instant>>`, sliding 15-minute window, locked when 5 failures are inside the window; uses an injected `java.time.Clock` (default `Clock.systemUTC()`); expired timestamps pruned on every call; if the map exceeds 10,000 keys, drop keys whose newest failure is outside the window.

`DELETE /api/session`: invalidate session if any, clear context, `204` (also with no session). `GET /api/me`: `200 MeView(UUID personId, UUID orgId, String name, String email, UUID managerId)` from `people.get(actor, actor.personId())`.

### 4.4 Session and cookie (`application.yml`, Task 3 only)
```yaml
spring:
  session:
    timeout: 12h            # idle timeout (max inactive interval)
server:
  servlet:
    session:
      timeout: 12h
      cookie:
        name: SESSION
        http-only: true
        secure: true
        same-site: lax
```
Implementer verifies these property names against Boot 4.2 (Spring Session properties moved in some Boot releases) by asserting the `Set-Cookie` header flags and `max_inactive_interval = 43200` in `AuthTest`. The session principal name is the person id string (fills `principal_name` index).

### 4.5 Tests log in like this
Task 3 creates two test-side helpers (no other task edits them):
```java
// server/src/test/java/com/greenwave/work/WebTest.java
@AutoConfigureMockMvc   // verify Boot 4 package (moved to spring-boot-webmvc-test)
public abstract class WebTest extends IntegrationTest {
  @Autowired protected MockMvc mvc;
  @Autowired private LoginAttempts loginAttempts;
  @BeforeEach void resetLoginAttempts() { loginAttempts.reset(); }
}
// server/src/test/java/com/greenwave/work/Logins.java
public final class Logins {
  public static ResultActions login(MockMvc mvc, String email, String password) throws Exception; // POST /api/session .with(csrf()), JSON body
  public static Cookie session(MockMvc mvc, String email, String password) throws Exception;      // asserts 200, returns the SESSION cookie
}
```
Subsequent requests pass `.cookie(session)` and, for writes, `.with(csrf())`. `IntegrationTest` is not modified.

---

## 5. Activity logging

One convention: the service method that changes data calls `activityLog.record(...)` as its last statement inside its `@Transactional` method, passing small view records (never entity objects, never `NewPerson`, never a hash or password). Entity names and payloads:

| entity | action(s) | entityId | before | after |
| --- | --- | --- | --- | --- |
| `organisation` | `create` | org id | null | `{id, name, timeZone}` |
| `person` | `create`, `deactivate` | person id | null / PersonView | PersonView (no hash) |
| `group` | `create` | group id | null | `{id, name, kind, leadId}` |
| `group` | `add_member`, `remove_member` | group id | null / `{personId}` | `{personId}` / null |
| `item` | `create` | item id | null | ItemView |
| `role` | `create` (seed), `update` | role id | null / RoleView | RoleView (permissions sorted) |
| `grant` | `create`, `revoke` | grant id | null / grant | `{id, roleId, personId, groupId, itemId, givenBy}` / null |

No-ops (repeat add, already inactive, duplicate grant) write nothing. Sign-in, sign-out and failed sign-ins are not logged (see 8.3). Setup paths use the `record(UUID orgId, ...)` overload (actor null).

---

## 6. Tests per module

| Task | Test class | Base | Fixtures added (exact signatures) | Notes |
| --- | --- | --- | --- | --- |
| 2 | `people/PeopleTest` | IntegrationTest | `Fixtures`: `public static final String PW = "correct-horse-battery"`; `public Actor org(String name)` (admin "Ann", `ann@<name lower>.test`) | built now |
| 3 | `auth/AuthTest` | `WebTest` | new files `WebTest`, `Logins` (4.5); no Fixtures edit | plan tests + cookie flags + `/api/csrf` sets cookie |
| 4 | `groups/GroupsTest` | IntegrationTest | none | plan test + removeMember no-op + MembershipGuard bean is invoked (test-local `@TestConfiguration` guard) + duplicate name CONFLICT |
| 5 | `tree/ItemsTest` | IntegrationTest | none | plan test + `ownerOf`, `exists`, `ancestorsAndSelf` empty for foreign item |
| 6 | `access/AccessTest` | IntegrationTest | `org` re-implemented via `OrganisationSetup` (same signature and emails); `public Actor person(Actor admin, String name, String email)`; `public UUID grantPerson(Actor by, String roleName, UUID personId, UUID itemId)`; `public UUID grantGroup(Actor by, String roleName, UUID groupId, UUID itemId)`; `public AccessFixture access()`; `public record AccessFixture(Actor admin, Actor cy, UUID team, UUID unit, UUID project, UUID task, UUID other)` | `access()`: org "A"; cy = `person(admin,"Cy","cy@a.test")`; team = TEAM "Team" led by cy, cy added as member; unit > project > {task, other} created by admin, no owners, no extra grants. grant helpers are direct SQL inserts with `given_by = by.personId()` |
| 7 | `access/GrantsTest`, `web/RoutesTest` | IntegrationTest / `WebTest` | `public UUID roleId(Actor in, String roleName)` | plus last-admin via group removal and role update |
| 8 | `web/src/AccessPage.test.tsx` | Vitest | `test-helpers.ts` `mockApi` | no server |
| all | `ModularityTest` | none | none | must pass after every task and every merge |

Conflict avoidance: Tasks 3, 4 and 5 must not edit `Fixtures.java` or `IntegrationTest.java`. Only Task 6 then Task 7 (sequential) edit `Fixtures.java`. Task 3 alone creates `WebTest` and `Logins`. A splitting of Fixtures into per-module files is therefore unnecessary.

---

## 7. Parallelisation and merge order

```
Task 2 (merged, gate checked)
   ├── Task 3 auth      ┐
   ├── Task 4 groups    ├─ parallel worktrees, each branched from the Task 2 commit
   ├── Task 5 tree      ┘
   └── Task 8 web UI (frontend only, against section 4 + API doc)
Task 6 (after 4 and 5 merged; 3 not required) -> Task 7 (after 3 and 6) -> Task 9 (after all)
```

Shared-file ownership during the parallel wave:

| File | Owner in the wave | Others |
| --- | --- | --- |
| `server/pom.xml` | Task 3 only (security starter, spring-security-test; spring-session-jdbc if absent) | 4/5 must not touch; if they think they need a dependency, stop and report |
| `application.yml` | Task 3 only | 4/5 must not touch |
| `Fixtures.java`, `IntegrationTest.java` | nobody | — |
| `shared/*`, `ApiErrors` | nobody (Task 7 later) | — |
| `package-info.java` | nobody adds one | — |
| migrations | each task its own V-number | — |
| `web/` (frontend) | Task 8 only | — |

Merge order: 5, then 4, then 3, then 8 (any time; it touches no server file). After each merge run `./mvnw -f server test` with `JAVA_HOME=C:\Program Files\Zulu\zulu-25`. Task 3 merges last in the server wave because it changes the pom and the web layer of every later test. Then 6, 7, 9 sequentially.

---

## 8. Risks and open decisions for the human

Items 8.1-8.3 touch Global Constraints and are NOT decided here; the design above assumes the stated default until you rule.

1. **GC "every query filters by org_id" vs sign-in.** `People.authenticate` must find a person by globally unique email without an org filter (sign-in has no org input). The email ruling implies this but does not say it. Default assumed: this single query is an accepted exception. Please confirm.
2. **GC "one `docker compose up` on a customer's own server" vs `Secure` cookie (plan Task 3).** *Decided:* implemented `COOKIE_SECURE` (default `true`) via `CookieSettings` (`app.cookie.secure`), documented in `README.md`. Browsers drop `Secure` cookies over plain HTTP except on `localhost`, so `COOKIE_SECURE=false` is available only for trusted networks without TLS; a TLS reverse proxy in front of port 8080 is recommended for real deployments.
3. **GC "every change is written to the activity log".** Sign-in, sign-out and failed attempts are treated as not being "changes" and are not logged. Confirm, or Task 3 must log them (needs an `activity` row with an org; unknown emails have none).
4. Directory reads (`GET /api/people`, `/api/groups`, `/api/roles`) are open to any signed-in person of the org so Project Managers can pick grantees. This exposes colleague names and emails to everyone in the org. Alternative: `ORG_MANAGE` only (then the Access page's pickers fail for Project Managers).
5. A team's lead is not automatically a member (so does not inherit team grants unless added). Flip if leads should always be members.
6. `LastAdminGuard` is extended beyond the plan's two cases (revoke, deactivate) to group-member removal and role edits that drop `ORG_MANAGE`, otherwise Review Focus 3 can be bypassed. `Roles.update` also requires the editor to hold every added permission (GC "nobody grants more than they hold"). Revoke requires holding the role's permissions (plan text). Confirm.
7. Spring Session and `LoginAttempts` state: throttling is per node and lost on restart (ruling); idle timeout 12 h, no absolute lifetime (the API draft says "idle and absolute"; absolute would need extra code).
8. CSRF token is not rotated on sign-in; acceptable with cookie storage and SameSite=Lax, low risk.
9. `GET /api/items` runs one `Access.can` per item (about 4 queries each). Fine for hundreds of items, slow for tens of thousands; Plan 2 should add a set-based `Access.viewable(actor)`.
10. Boot 4.2 / Security 7 / Jackson 3 API drift (test-autoconfigure package moves, session property names, Jackson mapper type, `csrf.spa()` behaviour). Implementers verify against the resolved versions and report differences rather than guessing; the `/api/csrf` endpoint removes dependence on `spa()` eager-cookie behaviour.
11. Task 2 in flight: if its public signatures differ from 1.3-1.4 (notably `authenticate`/`isActive` vs a `Credentials` record, or the system `ActivityLog` overload's shape), reconcile in Task 2 before forking 3/4/5.
12. Business rules are enforced in `web` for people/groups/items (ledger ruling), so any future non-web caller of `People.create` etc. bypasses permission checks. Acceptable for Plan 1; later plans must call `Access.require` themselves.
