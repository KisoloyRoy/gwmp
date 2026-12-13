# Task 7a implementation notes (for the implementer)

Goal: make `GrantsTest`, `RolesTest`, `LastAdminGuardTest` pass without editing them; keep the other 56 tests and `ModularityTest` green. Every method to fill throws `UnsupportedOperationException("task 7a")` or is a marked no-op; its Javadoc is the contract. Contract source: `plan-1-access-design.md` sections 3.2-3.7 and 5. Deviation: the "holds every permission of the role" check uses grants only, never the owner rule (see 2.6).

## 1. Files to fill
- `access/Access.grantedAt(actor, itemId)`: one query, same WHERE as `can`, `select distinct unnest(r.permissions)`; return an `EnumSet` (empty when itemId is unknown or in another org: reuse `items.ancestorsAndSelf`, empty -> empty set). No owner rule.
- `people/People.names`, `People.activeAmong`: one org-filtered query each (`id = any(cast(string_to_array(?, ',') as uuid[]))`); empty input -> empty result.
- `access/LastAdmins` (four checks), `access/LastAdminGuard` (replace the two no-op comments with the delegation calls).
- `access/Grants.grant/revoke/list` and the two `seedFirstAdmin` changes in its Javadoc.
- `access/Roles.list/update`.

## 2. Algorithms (stop at the first failure; on failure write nothing)
1. `grant`: (1) null g / null roleId / not exactly one of personId, groupId -> INVALID. (2) itemId given and `!items.exists` -> NOT_FOUND. (3) role `where id=? and org_id=?` -> else NOT_FOUND. (4) person: `people.get(actor, id)` (throws NOT_FOUND), `!active()` -> INVALID; group: `groups.get(actor, id)`. (5) `!access.can(actor, ACCESS_MANAGE, itemId)` -> FORBIDDEN. (6) `!access.grantedAt(actor, itemId).containsAll(rolePermissions)` -> FORBIDDEN. (7) existing identical row -> return its id (no activity). (8) insert, `given_by = actor.personId()`, log `grant/create`, before null, after `GrantSnapshot`.
2. `revoke`: (1) load grant `where id=? and org_id=?` -> else NOT_FOUND. (2) ACCESS_MANAGE at grant.itemId -> else FORBIDDEN. (3) role perms in `grantedAt(actor, grant.itemId)` -> else FORBIDDEN. (4) `lastAdmins.beforeRevoke(org, id)`. (5) delete, log `grant/revoke`, before `GrantSnapshot`, after null.
3. `list`: itemId given and not exists -> NOT_FOUND; `!can(ACCESS_MANAGE, itemId)` -> FORBIDDEN; rows `where org_id=? and item_id is not distinct from ?` order by `created_at, id`; names via `people.names` / `groups.names`, role name by join on roles (same org).
4. `Roles.update`: (1) null/empty/contains null -> INVALID. (2) `!can(actor, ORG_MANAGE, null)` -> FORBIDDEN (itemId MUST be null). (3) role in org -> else NOT_FOUND. (4) added = new - old; `!grantedAt(actor, null).containsAll(added)` -> FORBIDDEN. (5) old has ORG_MANAGE and new does not -> `lastAdmins.beforeRoleChange`. (6) same set -> return view, no log; else update, log `role/update` with `RoleView` before/after (TreeSet), return after.
5. `Roles.list`: `where org_id=? order by name, id`; no permission check.
6. Why grants only in step 6 / 3: ownership gives VIEW/EDIT on one item; a grant at that item flows to every child. `GrantsTest.ownershipDoesNotCountAsHoldingWhenGiving` pins it.

## 3. LastAdmins
Admin = active person with an org-wide (`item_id is null`) grant whose role has ORG_MANAGE, directly or via a group. Each entry point:
1. Lock: `jdbc.sql("select pg_advisory_xact_lock(hashtextextended(cast(? as text), 0))").param(orgId).query().listOfRows();` (a query, not `update()`; the function returns void). Alternative: `select id from organisations where id = ? for update`.
2. Read AFTER the lock: `select g.id, g.role_id, g.person_id, g.group_id from grants g join roles r on r.id = g.role_id and r.org_id = g.org_id where g.org_id = ? and g.item_id is null and 'ORG_MANAGE' = any(r.permissions)`.
3. `adminsExcluding(rows, exclusion)`: drop the excluded grant row / the rows of the excluded role; holders = person_ids plus `groups.members(org, groupIds)`; for a membership removal, recompute that one group's members minus the person; for a deactivation, remove the person; return `people.activeAmong(org, holders)`.
4. Refuse (CONFLICT, messages in the Javadoc) only if the removed thing contributes an admin now (`admins(none)` minus `admins(after)` is not empty) and `admins(after)` is empty. A non-admin grant, an item-scoped grant, an inactive holder: never refused.
5. Never write, never log. The lock is held until the caller commits, which is the point: the concurrency tests keep T1 open 1.5 s and require T2 to wait for it.

## 4. SQL shapes
- Identical grant: `select id from grants where org_id=? and role_id=? and person_id is not distinct from ? and group_id is not distinct from ? and item_id is not distinct from ?`. Plain `=` misses null columns; the unique key is `nulls not distinct`, so a racing insert raises `DuplicateKeyException`: catch it and re-select the id (no activity), or use `insert ... on conflict on constraint grants_no_duplicate do nothing returning id` and re-select when no row comes back.
- Permissions write: `update roles set permissions = cast(string_to_array(?, ',') as text[]) where id=? and org_id=?`; read: `array_to_string(permissions, ',')`, split, `Permission.valueOf`.
- UUID lists: comma-joined `String` + `cast(string_to_array(?, ',') as uuid[])`; filter nulls first.

## 5. Pitfalls
- `@Transactional` works only through the proxy: never call another public `@Transactional` method of the same bean from inside it (self-calls bypass the proxy). Write private helpers instead.
- `Map.of` throws on null values: use `GrantSnapshot` / `RoleView`, so null keys are written as JSON null (tests check all six keys exist).
- `ActivityLog.record(actor, ...)` for signed-in writes; `record(orgId, null, ...)` only for setup (`seedFirstAdmin`).
- `seedFirstAdmin`: refuse with CONFLICT if the org already has any grant (an unguarded public method that makes anyone an admin). `OrganisationSetup` still calls it on an empty org.
- Organisation-level checks pass `itemId = null`. `can(actor, ORG_MANAGE, someItem)` is true for an item-scoped Admin.
- No composite foreign keys in V6: the database lets you insert another organisation's role, person, group or item. Steps 2-4 of `grant` are the only guard.
- `PeopleTest`/`GroupsTest` replace `LastAdminGuard` with a Mockito mock: inject `LastAdmins` (not `LastAdminGuard`) into Grants/Roles, as the skeleton constructors already do.
- `LastAdmins` methods are package-private; if you want a "must be in a transaction" check, use `TransactionSynchronizationManager.isActualTransactionActive()` rather than `@Transactional(MANDATORY)` on them.
- AssertJ `.extracting("code")` on a non-`AppException` raises `IntrospectionError`: every refusal must be an `AppException` with a `Code`, never `IllegalArgumentException` or a raw `DataAccessException`.

## 6. Done when
`./mvnw test` exits 0 with 97 tests (56 old + 41 new) and you edited no test file.
