# Plan 1 API: Sign-in, Organisation, People and Access

Status: implemented on branch `plan-1-access` (Plan 1: Tasks 3 and 7, including `fix7b` refinements). Choices resolved during implementation are noted below; remaining open policy confirmations are summarised in section 11.

Sources: `docs/superpowers/plans/2026-12-13-plan-1-access.md`, `docs/superpowers/specs/2026-12-13-work-management-design.md`, and the "Rulings" section of `.superpowers/sdd/2026-12-13-plan-1-access/progress.md`.

## 1. Route overview

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| POST | `/api/session` | none (public, CSRF token needed) | Sign in with email and password |
| DELETE | `/api/session` | signed in | Sign out |
| GET | `/api/me` | signed in | Who am I (proposed shape) |
| GET | `/api/people` | signed in (org member) | List people in the organisation |
| POST | `/api/people` | `ORG_MANAGE` | Create a person |
| POST | `/api/people/{id}/deactivate` | `ORG_MANAGE` | Deactivate a person and end their access |
| GET | `/api/groups` | signed in (org member) | List teams and custom groups |
| POST | `/api/groups` | `ORG_MANAGE` | Create a team or custom group |
| POST | `/api/groups/{id}/members` | `ORG_MANAGE` | Add a person to a group (idempotent) |
| DELETE | `/api/groups/{id}/members/{personId}` | `ORG_MANAGE` | Remove a person from a group (no-op if not a member) |
| GET | `/api/items` | signed in; returns only viewable items | List items the caller can view, plus ancestor titles |
| POST | `/api/items` | `ORG_MANAGE` (top level) or `WORK_CREATE` on the parent | Create an item in the place tree |
| GET | `/api/grants` | `ACCESS_MANAGE` on the item | List who has access at an item or organisation-wide |
| POST | `/api/grants` | `ACCESS_MANAGE` on the item, and every permission in the role held via grants there | Give a role to a person or group |
| DELETE | `/api/grants/{id}` | `ACCESS_MANAGE` on the grant's item, and every permission in the role held via grants there | Remove a grant |
| GET | `/api/roles` | signed in (org member) | List roles and their permissions |
| PUT | `/api/roles/{id}` | `ORG_MANAGE` | Replace a role's permission set |

Note: the plan writes `PUT /api/roles` without an id. This document uses `PUT /api/roles/{id}` because `Roles.update(Actor, UUID roleId, Set<Permission>)` needs a role id. `ApiErrors` sets `title` to the `Code` enum name (e.g. `"CONFLICT"`, `"INVALID"`, `"FORBIDDEN"`) rather than `"Conflict"` as shown in some examples below; clients rely on `status` and `detail`.

## 2. Conventions

### 2.1 Authentication and session cookie
- Sign-in is email and password. Single sign-on comes later.
- On success the server creates a Spring Session (JDBC store) and sets the cookie `SESSION`: HttpOnly, Secure, SameSite=Lax. Idle and absolute lifetime is 12 hours.
- Every route except `POST /api/session` needs that cookie. Without a valid session the answer is `401`.
- Secure cookies are sent only over HTTPS, except on `localhost`.
- `ActiveAccountFilter` runs on every authenticated request. If the person has been deactivated, it ends the session and answers `401`, so a deactivation takes effect on the person's very next request.

### 2.2 CSRF flow
CSRF protection is on, configured for a single-page app (`csrf.spa()`).
1. The server sets a readable cookie `XSRF-TOKEN`. The client must have it before its first write, including `POST /api/session`. The server must issue it on the first GET (ledger pre-flight finding) (proposed mechanism: any `GET`, for example the app's first `GET /api/me`, returns `401` plus the cookie).
2. On every `POST`, `PUT`, `DELETE` the client copies the cookie value into the header `X-XSRF-TOKEN`. `web/src/api.ts` does this.
3. A write with a missing or wrong token is refused with `403`. This `403` comes from the security layer and is not a permission failure; its body may not be the ProblemDetail used elsewhere (proposed: map it to a ProblemDetail with `title` "Forbidden" so clients can show one error format).
4. `GET` requests need no token.

### 2.3 Error format
Errors are RFC 9457 `ProblemDetail` (`application/problem+json`). `ApiErrors` maps `AppException(Code, message)`:

| Code | Status | Meaning |
| --- | --- | --- |
| `INVALID` | 400 | Body or parameters fail validation or a rule |
| `UNAUTHORISED` | 401 | No session, bad credentials, or deactivated person |
| `FORBIDDEN` | 403 | Signed in but lacks the permission |
| `NOT_FOUND` | 404 | Id does not exist **or belongs to another organisation** |
| `CONFLICT` | 409 | Clashes with existing data or a protected rule |
| `TOO_MANY` | 429 | Too many failed sign-ins |

Example body (the field set beyond `status` and `detail` is **proposed**; `detail` carries the exception message shown to users, as in the Access screen's alert):

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "The last admin cannot be removed"
}
```

Request-shape errors use the same format, with a generic `detail` that does not echo the input:

| Case | Status | Example |
| --- | --- | --- |
| A path variable or query parameter of the wrong type (for example a malformed uuid) | 400 | `DELETE /api/grants/not-a-uuid`, `GET /api/grants?itemId=abc` |
| A required query parameter is missing | 400 | |
| A body that is missing, not JSON, or has a value of the wrong type | 400 | |
| A body sent with a content type other than JSON | 415 | `POST /api/people` with `Content-Type: text/plain` |

Validation failures (Bean Validation) are `400`. **(proposed)** They add an `errors` array: `[{"field": "password", "message": "must be at least 12 characters"}]`.

### 2.4 Organisation scoping
- Every table except `organisations` and the Spring Session tables carries `org_id`, and every query filters by it. The organisation always comes from the session (`Actor(orgId, personId)` via `CurrentActor.require()`); it is never taken from a request.
- Any id from another organisation (person, group, item, role, grant, parent) is answered exactly as a missing id: `404`, never data and never `403`.
- An administrator of one organisation holds nothing in another.

### 2.5 Permissions model
- Permissions only add; there are no deny rules.
- A grant (role + person or group + item) covers the item and everything below it. A grant with no item is organisation-wide. Group grants apply to all members.
- An item's owner has `WORK_VIEW` and `WORK_EDIT` on that item only.
- A check with no item is satisfied only by organisation-wide grants.
- Default: a new person sees only their own work and projects granted to their teams. No implicit team rule exists.
- Nobody grants more than they hold.
- Controllers call `Access.require` before People, Groups and Items; `Grants` and `Roles` enforce their own rules internally (ledger ruling).

### 2.6 Activity log
Every successful write (create, deactivate, add member, grant, revoke, role update, item create) writes an `activity` row in the same database transaction as the change, so both succeed or neither does. Rows hold actor, entity, entity id, action, before and after. The log never contains a password or hash (ledger ruling). The actor is null only for system paths such as organisation setup (ledger ruling: `actor_id` is nullable).

### 2.7 Idempotency
- `POST /api/groups/{id}/members` is idempotent: adding an existing member is a no-op that succeeds.
- Other `POST` routes are not idempotent. Repeating `POST /api/people` with the same email gives `409`.
- `DELETE /api/grants/{id}` on an already removed grant gives `404` (proposed; the plan does not say).
- `POST /api/people/{id}/deactivate` on an already inactive person is a no-op returning success (proposed).

### 2.8 Other conventions
- Ids are UUIDs. Bodies are JSON, `Content-Type: application/json`.
- Email is trimmed and lower-cased on input and stored that way, so ` ANN@A.test ` and `ann@a.test` are one person. Email is unique across the whole system, not per organisation, because sign-in has no organisation field (ledger ruling).
- Create routes answer `201 Created` with a `Location` header and `{ "id": "..." }` **(proposed)**. Writes without a body result return `204 No Content` **(proposed)**.
- Paging: none in Plan 1; list routes return full arrays **(proposed)**. List responses are plain JSON arrays, not envelopes **(proposed)**.
- Timestamps are ISO-8601 UTC. The organisation time zone defaults to `Asia/Kolkata`.

---

## 3. Sign-in and session

### 3.1 POST /api/session

**Purpose:** sign in with email and password and start a session.

**Auth / CSRF:** no session needed. CSRF token required (`X-XSRF-TOKEN`); without it `403`.

**Permission:** none.

**Request body**

| Field | Type | Rules |
| --- | --- | --- |
| `email` | string | Required. Trimmed and lower-cased before lookup |
| `password` | string | Required, not empty |

No length rule is applied at sign-in (the 12-character minimum applies when a password is set).

**Success:** `200 OK`, sets the `SESSION` cookie. Body **(proposed)** is the same as `GET /api/me`.

**Errors**

| Status | When |
| --- | --- |
| 400 | Body missing, not JSON, or `email`/`password` absent |
| 401 | Unknown email, wrong password, or the person is deactivated. The body is identical in every case so callers cannot tell which email exists |
| 403 | CSRF token missing or wrong |
| 429 | Five failed attempts for this email in the last 15 minutes. While locked, even the correct password is refused with 429 |

**Business logic**
1. Normalise the email (trim, lower-case). The organisation is found from the email, since emails are globally unique.
2. If this email already has five failures within 15 minutes, answer `429` before checking the password.
3. Verify the password with Argon2. If the email is unknown, the person is inactive or the password is wrong, record a failure and answer the same `401` body.
4. Failures are counted per email, including for unknown emails, so the response never reveals whether an account exists. The counter is held in memory (`LoginAttempts`): it is lost on restart and not shared between server nodes (ledger ruling; no table, so no `org_id`).
5. On success the session is created. (Proposed: clear the failure count for the email.)

**Example**

Request
```http
POST /api/session
X-XSRF-TOKEN: 3f1c...
Content-Type: application/json

{ "email": " Ann@A.test ", "password": "correct-horse-battery" }
```
Response `200`
```json
{ "personId": "7d1e...", "orgId": "b2a0...", "name": "Ann", "email": "ann@a.test" }
```
Failure `401` (same text for wrong password and unknown email)
```json
{ "type": "about:blank", "title": "Unauthorized", "status": 401, "detail": "Email or password is wrong" }
```
Locked `429`
```json
{ "type": "about:blank", "title": "Too Many Requests", "status": 429, "detail": "Too many sign-in attempts. Try again later" }
```

### 3.2 DELETE /api/session

**Purpose:** sign out.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** none beyond being signed in.

**Success:** `204 No Content`; the session is deleted and the cookie cleared. (Proposed: signing out with no or expired session also returns `204`, so the client can always clear its state.)

**Errors:** `403` if the CSRF token is missing or wrong.

**Business logic**
1. Destroy the server-side session row.
2. Clear the `SESSION` cookie.

**Example:** `DELETE /api/session` returns `204` with no body.

### 3.3 GET /api/me

**Purpose:** return the signed-in person, used by the app to decide between the sign-in and the main screens. The plan lists the route but not its response; the shape below is **(proposed)**.

**Auth / CSRF:** session cookie. No token needed (GET).

**Permission:** none beyond being signed in.

**Success:** `200 OK`

| Field | Type | Notes |
| --- | --- | --- |
| `personId` | uuid | |
| `orgId` | uuid | |
| `name` | string | |
| `email` | string | lower-case |
| `managerId` | uuid or null | |

Never includes the password hash.

**Errors:** `401` if there is no session, the session expired (12 hours), or the person was deactivated (the session is ended at that moment).

**Business logic**
1. `ActiveAccountFilter` loads the person through the people module's public API; if not active, end the session and answer `401`.
2. Otherwise return the person for the session's actor.

**Example**

Response `200`
```json
{ "personId": "7d1e...", "orgId": "b2a0...", "name": "Ann", "email": "ann@a.test", "managerId": null }
```
Response `401` (deactivated, or not signed in)
```json
{ "type": "about:blank", "title": "Unauthorized", "status": 401, "detail": "Sign in required" }
```

---

## 4. People

Types from the plan: `record NewPerson(String name, String email, String password, UUID managerId)`. `PersonView` never carries the password hash.

### 4.1 GET /api/people

**Purpose:** list people in the caller's organisation (used for pickers and the people admin screen). The plan names the route but not its permission or shape.

**Auth / CSRF:** session cookie. No token (GET).

**Permission:** any signed-in person in the organisation (picker data; see `plan-1-access-design.md` §8.4).

**Query params:** none in Plan 1. The route returns all people of the organisation, active ones first (then by name); there is no `active` filter. Callers filter on the `active` field.

**Success:** `200 OK`, array of `PersonView`

| Field | Type |
| --- | --- |
| `id` | uuid |
| `name` | string |
| `email` | string (lower-case) |
| `managerId` | uuid or null |
| `active` | boolean |

**Errors:** `401` no session.

**Business logic**
1. Query only rows with the caller's `org_id`.
2. Map to `PersonView`; the hash is never selected into the view.

**Example**
```json
[
  { "id": "7d1e...", "name": "Ann", "email": "ann@a.test", "managerId": null, "active": true },
  { "id": "9c40...", "name": "Cy", "email": "cy@a.test", "managerId": "7d1e...", "active": true }
]
```

### 4.2 POST /api/people

**Purpose:** create a person with a password in the caller's organisation.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE` (organisation-wide).

**Request body (`NewPerson`)**

| Field | Type | Rules |
| --- | --- | --- |
| `name` | string | Required, not blank (proposed: max 200) |
| `email` | string | Required, valid email format. Trimmed and lower-cased before storing and checking |
| `password` | string | Required, at least 12 characters, else `INVALID`. Stored as an Argon2 hash |
| `managerId` | uuid or null | Optional. Must be a person in the same organisation, else 404 |

**Success:** `201 Created`, `{ "id": "<new person id>" }` (shape proposed).

**Errors**

| Status | When |
| --- | --- |
| 400 | Name blank, email malformed or missing, password under 12 characters |
| 401 | No session or deactivated caller |
| 403 | Caller lacks `ORG_MANAGE`; or CSRF token missing |
| 404 | `managerId` is not a person in the caller's organisation (including a valid id from another organisation) |
| 409 | The email already belongs to a person, in any organisation, after trimming and lower-casing (` ANN@A.test ` clashes with `ann@a.test`) |

**Business logic**
1. Require `ORG_MANAGE`.
2. Normalise email (trim, lower-case).
3. Reject passwords shorter than 12 characters with 400.
4. If `managerId` is given, look it up in the caller's organisation; otherwise 404.
5. Reject a duplicate email with 409. Email is unique across all organisations (ledger ruling).
6. Hash the password with Argon2 and insert the person as active, with the caller's `org_id`.
7. In the same transaction, write an activity row `people / create`. The `after` value has no password or hash.

**Example**

Request
```json
{ "name": "Cy", "email": " Cy@A.test ", "password": "correct-horse-battery", "managerId": null }
```
Response `201`
```json
{ "id": "9c40..." }
```
Response `409`
```json
{ "type": "about:blank", "title": "Conflict", "status": 409, "detail": "A person with this email already exists" }
```

### 4.3 POST /api/people/{id}/deactivate

**Purpose:** deactivate a person. Their sessions stop working on their next request. Nothing is deleted.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE`.

**Path param:** `id` (uuid), a person in the caller's organisation.

**Request body:** none.

**Success:** `204 No Content` (proposed).

**Errors**

| Status | When |
| --- | --- |
| 401 | No session or deactivated caller |
| 403 | Caller lacks `ORG_MANAGE`; or CSRF token missing |
| 404 | `id` does not exist or is in another organisation |
| 409 | The person is the last holder of organisation-wide `ORG_MANAGE`. The caller may be that same person |

**Business logic**
1. Require `ORG_MANAGE`.
2. Load the person in the caller's organisation; otherwise 404.
3. Run every `DeactivationGuard` bean (`check(orgId, personId)`). `LastAdminGuard` (in the access module) refuses with `CONFLICT` if the person holds the last organisation-wide `ORG_MANAGE` (directly or through a group).
4. Set `active = false`. Because `ActiveAccountFilter` checks activity on every request, the person's next request ends their session and gets `401`, even though their session cookie is still unexpired.
5. Same transaction: activity row `people / deactivate` with before and after.

**Example**

Request: `POST /api/people/9c40.../deactivate` with no body.
Response `204`.
Response `409`
```json
{ "type": "about:blank", "title": "Conflict", "status": 409, "detail": "The last admin cannot be deactivated" }
```
Afterwards, the deactivated person's `GET /api/me` returns `401`.

---

## 5. Groups

Types from the plan: `enum Kind { TEAM, CUSTOM }`. A team is a group with a lead.

### 5.1 GET /api/groups

**Purpose:** list teams and custom groups, for pickers and the admin screen. Shape not specified in the plan.

**Auth / CSRF:** session cookie. No token (GET).

**Permission:** any signed-in person in the organisation (picker data; see `plan-1-access-design.md` §8.4).

**Success:** `200 OK`, array

| Field | Type |
| --- | --- |
| `id` | uuid |
| `name` | string |
| `kind` | `TEAM` or `CUSTOM` |
| `leadId` | uuid or null |
| `memberIds` | array of uuid |

**Errors:** `401`.

**Business logic:** return only groups with the caller's `org_id`.

**Example**
```json
[ { "id": "c5aa...", "name": "Automation squad", "kind": "TEAM", "leadId": "7d1e...", "memberIds": ["7d1e...", "9c40..."] } ]
```

### 5.2 POST /api/groups

**Purpose:** create a team or custom group.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE`.

**Request body** (field names proposed, taken from `Groups.create(Actor, String name, Kind kind, UUID leadId)`)

| Field | Type | Rules |
| --- | --- | --- |
| `name` | string | Required, not blank |
| `kind` | `TEAM` or `CUSTOM` | Required |
| `leadId` | uuid or null | Required when `kind` is `TEAM`; optional for `CUSTOM`. Must be a person in the caller's organisation |

**Success:** `201 Created`, `{ "id": "..." }` (proposed shape).

**Errors**

| Status | When |
| --- | --- |
| 400 | Name blank, `kind` missing or not a known value, or `kind` is `TEAM` with no `leadId` |
| 401 / 403 | No session or deactivated caller / lacks `ORG_MANAGE` or CSRF token missing |
| 404 | `leadId` is not a person in the caller's organisation |

**Business logic**
1. Require `ORG_MANAGE`.
2. A `TEAM` must have a lead, else `INVALID`.
3. The lead is verified through the people module's public lookup (`People.get`), so another organisation's person gives 404.
4. Insert the group with the caller's `org_id`. (Proposed: the lead is not added as a member automatically; add them with the members route.)
5. Same transaction: activity row `groups / create`.

**Example**

Request
```json
{ "name": "Automation squad", "kind": "TEAM", "leadId": "7d1e..." }
```
Response `201`
```json
{ "id": "c5aa..." }
```
Response `400` (team without lead)
```json
{ "type": "about:blank", "title": "Bad Request", "status": 400, "detail": "A team needs a lead" }
```

### 5.3 POST /api/groups/{id}/members

**Purpose:** add a person to a group. Repeating the call is harmless.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE`.

**Path param:** `id` (uuid) of a group in the caller's organisation.

**Request body**

| Field | Type | Rules |
| --- | --- | --- |
| `personId` | uuid | Required. Must be a person in the caller's organisation (field name proposed) |

**Success:** `204 No Content` whether the person was added now or was already a member (proposed status).

**Errors**

| Status | When |
| --- | --- |
| 400 | `personId` missing or not a uuid |
| 401 / 403 | No session or deactivated caller / lacks `ORG_MANAGE` or CSRF token missing |
| 404 | The group or the person does not exist in the caller's organisation, including valid ids from another organisation |

**Business logic**
1. Require `ORG_MANAGE`.
2. Resolve the group in the caller's organisation, else 404.
3. Resolve the person through the people module's public lookup (`People.get`); another organisation's person gives 404.
4. If the person is already a member, do nothing (no-op, no second row, no error). (Proposed: no activity row for the no-op.)
5. Otherwise insert the membership and write activity `groups / add_member` in the same transaction.

**Example**

Request
```json
{ "personId": "9c40..." }
```
Response `204` (also on the repeat call).

### 5.4 DELETE /api/groups/{id}/members/{personId}

**Purpose:** remove a person from a group. Repeating the call, or removing someone who is not a member, is harmless.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE`.

**Path params:** `id` (uuid) of a group and `personId` (uuid) of a person, both in the caller's organisation.

**Success:** `204 No Content`, also when the person is not a member (no-op, no activity row).

**Errors**

| Status | When |
| --- | --- |
| 400 | An id is not a uuid |
| 401 / 403 | No session or deactivated caller / lacks `ORG_MANAGE` or CSRF token missing |
| 404 | The group or the person does not exist in the caller's organisation, including valid ids from another organisation |
| 409 | The person is the last organisation admin and holds that access only through this group |

**Business logic**
1. Require `ORG_MANAGE`.
2. Resolve the group and the person in the caller's organisation, else 404.
3. If the person is not a member, do nothing.
4. Otherwise apply the last-admin rule (409 if this would leave the organisation with no active admin), delete the membership and write activity `groups / remove_member` in the same transaction.

Response `204` (also on the repeat call).

---

## 6. Items (the place tree)

The minimal work item from Task 5: `work_items(id, org_id, parent_id null, title, owner_id null)`. Plan 2 adds type, status and dates.

### 6.1 GET /api/items

**Purpose:** return the items the caller may view, plus the titles of their ancestors so the tree can be drawn.

**Auth / CSRF:** session cookie. No token (GET).

**Permission:** none to call it; the result is filtered to items where `Access.can(actor, WORK_VIEW, item)` is true. Ancestors the caller cannot view appear only as titles.

**Query params:** none specified in the plan. (Proposed: no paging in Plan 1.)

**Success:** `200 OK`. The plan does not fix the shape. **(proposed)**

```json
{
  "items": [ { "id": "...", "parentId": "...", "title": "...", "ownerId": null } ],
  "ancestors": [ { "id": "...", "parentId": null, "title": "..." } ]
}
```
`items` are viewable items. `ancestors` are items the caller cannot view but whose titles are needed to place `items`; they carry only `id`, `parentId`, `title` and nothing else.

**Errors:** `401`.

**Business logic**
1. Only items with the caller's `org_id` are considered.
2. An item is viewable if a grant covers it (grants flow down from ancestors; group grants apply to members) with `WORK_VIEW` in the role, or the caller owns it (owners have `WORK_VIEW` and `WORK_EDIT` on that item only).
3. For each viewable item, add the ancestors, found with the recursive `Items.ancestorsAndSelf` (self first, root last), to the `ancestors` list as titles only.
4. A person with no grants and no owned items gets empty lists.

**Example**
```json
{
  "items": [ { "id": "t1", "parentId": "p1", "title": "Commission line 3", "ownerId": "9c40..." } ],
  "ancestors": [ { "id": "p1", "parentId": "u1", "title": "Plant Pune" }, { "id": "u1", "parentId": null, "title": "West Unit" } ]
}
```

### 6.2 POST /api/items

**Purpose:** create an item at the top of the tree or under a parent.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** top-level (no `parentId`): `ORG_MANAGE`. Child: `WORK_CREATE` on the parent item.

**Request body** (field names proposed, from `Items.create(Actor, String title, UUID parentId, UUID ownerId)`)

| Field | Type | Rules |
| --- | --- | --- |
| `title` | string | Required, not blank (proposed: max 300) |
| `parentId` | uuid or null | Null means top level. Must be an item in the caller's organisation |
| `ownerId` | uuid or null | Optional. Must be a person in the caller's organisation (proposed check) |

**Success:** `201 Created`, `{ "id": "..." }` (proposed shape).

**Errors**

| Status | When |
| --- | --- |
| 400 | Title blank or missing |
| 401 / 403 | No session or deactivated caller / the permission above is missing, or CSRF token missing |
| 404 | `parentId` (or `ownerId`) does not exist or is in another organisation. Checked before permission, so a stranger's valid id never gives 403 |

**Business logic**
1. If `parentId` is given, resolve it in the caller's organisation; otherwise 404 (an id from another organisation is the same 404).
2. Check the permission: `WORK_CREATE` on the parent for a child, `ORG_MANAGE` organisation-wide for a top-level item.
3. Insert with the caller's `org_id`.
4. Same transaction: activity row `work_items / create`.

**Example**

Request
```json
{ "title": "Commission line 3", "parentId": "p1", "ownerId": null }
```
Response `201`
```json
{ "id": "t1" }
```

---

## 7. Grants

Records from the plan:
- `record NewGrant(UUID roleId, UUID personId, UUID groupId, UUID itemId)`
- `record GrantView(UUID id, String who, String role, String givenBy)`

A grant has a role, exactly one of person or group, and an item. A null `itemId` means the whole organisation. The `grants` table also stores `given_by` (the grantor), added by ledger ruling because `GrantView.givenBy` needs it.

### 7.1 GET /api/grants

**Purpose:** list the grants at one item, or organisation-wide, with who holds them. Feeds the Access page (columns Who, Role, Given by).

**Auth / CSRF:** session cookie. No token (GET).

**Permission:** `ACCESS_MANAGE` on the item, or organisation-wide when `itemId` is omitted **(proposed for reads; the plan states the rule for granting and revoking)**.

**Query params**

| Param | Type | Rules |
| --- | --- | --- |
| `itemId` | uuid, optional | Omitted means organisation-wide grants (`Grants.list(actor, null)`). Must be an item in the caller's organisation |

(Proposed: exact grants on that item only, not inherited ones.)

**Success:** `200 OK`, array of `GrantView`

| Field | Type | Notes |
| --- | --- | --- |
| `id` | uuid | Grant id, used by DELETE |
| `who` | string | Person or group name (looked up through the people and groups modules, never their tables) |
| `role` | string | Role name |
| `givenBy` | string | Name of the person who gave it |

**Errors:** `401`; `403` lacking `ACCESS_MANAGE` there; `404` `itemId` unknown or in another organisation.

**Business logic**
1. Resolve `itemId` in the caller's organisation else 404.
2. Require `ACCESS_MANAGE` on it.
3. Return grants with the caller's `org_id` and that `item_id`, with `who`, `role` and `givenBy` resolved to names.

**Example**
```http
GET /api/grants?itemId=p1
```
```json
[ { "id": "g1", "who": "Automation squad", "role": "Contributor", "givenBy": "Priya" } ]
```

### 7.2 POST /api/grants

**Purpose:** give a role to a person or group at an item, or organisation-wide.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ACCESS_MANAGE` on the item, **and** the caller must hold every permission in the role at that item (nobody grants more than they hold). For an organisation-wide grant (null `itemId`) the caller must hold `ACCESS_MANAGE` and every permission of the role organisation-wide.

**Request body (`NewGrant`)**

| Field | Type | Rules |
| --- | --- | --- |
| `roleId` | uuid | Required. A role in the caller's organisation |
| `personId` | uuid or null | Exactly one of `personId` and `groupId` must be set |
| `groupId` | uuid or null | See above |
| `itemId` | uuid or null | Null means the whole organisation. Otherwise an item in the caller's organisation |

**Success:** `201 Created`, `{ "id": "<grant id>" }` (proposed shape).

**Errors**

| Status | When |
| --- | --- |
| 400 | Both or neither of `personId` and `groupId` given; `roleId` missing |
| 401 | No session or deactivated caller |
| 403 | The caller lacks `ACCESS_MANAGE` at the item; or the role holds a permission the caller does not hold at that item (for example an Admin grant by a Project Manager, or a grant at the unit when the caller holds the role only on a project below it); or CSRF token missing |
| 404 | The role, person, group or item does not exist in the caller's organisation, including valid ids from another organisation |

**Business logic**
1. Validate that exactly one of person or group is set; else `INVALID`.
2. Resolve role, person or group, and item inside the caller's organisation; anything else is 404 (checked before permission).
3. Require `ACCESS_MANAGE` for the caller at `itemId`.
4. For each permission in the role, require that `Access.can(caller, permission, itemId)` is true; the first one missing gives `FORBIDDEN`. Access is evaluated at the item the grant is made on, so a permission held only on a project below the unit does not allow granting at the unit.
5. Insert the grant with `given_by` = the caller.
6. Same transaction: activity row `grants / create`.
7. Granting an identical grant again is idempotent: returns the existing grant id with no new row and no activity.

**Example**

Request
```json
{ "roleId": "r-contrib", "personId": null, "groupId": "c5aa...", "itemId": "p1" }
```
Response `201`
```json
{ "id": "g1" }
```
Response `403`
```json
{ "type": "about:blank", "title": "Forbidden", "status": 403, "detail": "You cannot give permissions you do not hold" }
```

### 7.3 DELETE /api/grants/{id}

**Purpose:** remove a grant.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ACCESS_MANAGE` on the grant's item (organisation-wide for an organisation-wide grant), plus every permission in the grant's role held through grants at that item (`Access.grantedAt`).

**Path param:** `id` (uuid) of a grant in the caller's organisation.

**Success:** `204 No Content` (proposed status).

**Errors**

| Status | When |
| --- | --- |
| 401 / 403 | No session or deactivated caller / the caller lacks `ACCESS_MANAGE` on the item, or CSRF token missing |
| 404 | The grant does not exist or is in another organisation (also an already removed grant, proposed) |
| 409 | The grant is the last organisation-wide grant that gives `ORG_MANAGE` (for example the seeded Admin grant) |

**Business logic**
1. Load the grant in the caller's organisation else 404.
2. Require `ACCESS_MANAGE` at its item.
3. `LastAdminGuard`: if removing it would leave no active holder of organisation-wide `ORG_MANAGE`, answer `CONFLICT`.
4. Delete the grant.
5. Same transaction: activity row `grants / revoke` with the grant before.

**Example**

`DELETE /api/grants/g1` returns `204`.
Last admin:
```json
{ "type": "about:blank", "title": "Conflict", "status": 409, "detail": "The last admin cannot be removed" }
```

---

## 8. Roles

### 8.1 GET /api/roles

**Purpose:** list the organisation's roles and their permissions, for the role picker and the role editor.

**Auth / CSRF:** session cookie. No token (GET).

**Permission:** any signed-in person in the organisation (picker data; see `plan-1-access-design.md` §8.4).

**Success:** `200 OK`, array **(proposed shape)**

| Field | Type |
| --- | --- |
| `id` | uuid |
| `name` | string |
| `permissions` | array of `Permission` names |

**Errors:** `401`; `403`.

**Business logic:** return roles with the caller's `org_id`: the five seeded roles plus any added later.

**Example**
```json
[
  { "id": "r-viewer", "name": "Viewer", "permissions": ["WORK_VIEW"] },
  { "id": "r-contrib", "name": "Contributor", "permissions": ["WORK_VIEW", "WORK_CREATE", "WORK_EDIT"] }
]
```

### 8.2 PUT /api/roles/{id}

**Purpose:** replace a role's permission set. Role changes apply at once to everyone who holds the role by any grant.

**Auth / CSRF:** session cookie and `X-XSRF-TOKEN`.

**Permission:** `ORG_MANAGE` only. A holder of `ACCESS_MANAGE` (for example a Project Manager) cannot edit roles, because adding permissions to a role would widen grants already given.

**Path param:** `id` (uuid) of a role in the caller's organisation.

**Request body**

| Field | Type | Rules |
| --- | --- | --- |
| `permissions` | array of `Permission` | Required. Values must be in the enum (section 10). (Proposed: may not be empty) |

**Success:** `200 OK` with the updated role (proposed; `204` is acceptable).

**Errors**

| Status | When |
| --- | --- |
| 400 | `permissions` missing, or contains an unknown value |
| 401 | No session or deactivated caller |
| 403 | Caller lacks `ORG_MANAGE`; or CSRF token missing |
| 404 | Role does not exist or belongs to another organisation |
| 409 | The change would remove `ORG_MANAGE` from the last role giving anyone organisation-wide `ORG_MANAGE`. |

**Business logic**
1. Resolve the role in the caller's organisation, else 404.
2. Require `ORG_MANAGE` organisation-wide; otherwise `FORBIDDEN` (the test: a Project Manager updating Viewer to `{ORG_MANAGE}` is refused).
3. Replace the stored `permissions` array.
4. Same transaction: activity row `roles / update` with before and after sets.

**Example**

Request
```json
{ "permissions": ["WORK_VIEW", "REPORT_APPROVE"] }
```
Response `200`
```json
{ "id": "r-viewer", "name": "Viewer", "permissions": ["WORK_VIEW", "REPORT_APPROVE"] }
```

---

## 9. Seeded roles

`OrganisationSetup.create(orgName, admin)` seeds these five roles in every new organisation and gives the first admin the Admin role organisation-wide (the seed grant's `given_by` is that first admin). The first admin is created from environment variables at first start (`ORG_NAME`, `ADMIN_NAME`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`) only if no organisation exists.

| Role | WORK_VIEW | WORK_CREATE | WORK_EDIT | REPORT_APPROVE | MONEY_VIEW | ACCESS_MANAGE | ORG_MANAGE |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| Admin | yes | yes | yes | yes | yes | yes | yes |
| Project Manager | yes | yes | yes | yes | no | yes | no |
| Team Lead | yes | yes | yes | yes | no | no | no |
| Contributor | yes | yes | yes | no | no | no | no |
| Viewer | yes | no | no | no | no | no | no |

Roles can be edited later by `ORG_MANAGE` holders (`PUT /api/roles/{id}`), so an organisation's roles may differ from this table.

## 10. Permission enum

```java
enum Permission { WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, MONEY_VIEW, ACCESS_MANAGE, ORG_MANAGE }
```

| Value | Meaning in Plan 1 |
| --- | --- |
| `WORK_VIEW` | See an item and everything below it |
| `WORK_CREATE` | Create items under an item |
| `WORK_EDIT` | Change an item (used from Plan 2) |
| `REPORT_APPROVE` | Review and approve reports (used from Plan 3 onward) |
| `MONEY_VIEW` | See rates, cost and billing (separate permission per the spec) |
| `ACCESS_MANAGE` | Give and remove grants at an item, within what the caller holds |
| `ORG_MANAGE` | Manage people, groups, roles and top-level items |

JSON uses the enum names as written above (proposed; the plan's UI text uses forms such as `org.manage`, which this document does not adopt).

## 11. Resolved implementation points

How the open questions from the initial draft were settled in Plan 1:
1. **Read permissions for pickers (`GET /api/people`, `/groups`, `/roles`, `/grants`):** `/people`, `/groups`, and `/roles` are open to any signed-in member of the organisation so Project Managers can populate Access page pickers; `GET /api/grants` requires `ACCESS_MANAGE` on the target item (or org-wide).
2. **Response shapes:** `GET /api/me`, `GET /api/items`, and list routes follow the shapes above (plain arrays, no paging in Plan 1).
3. **Revoking a grant:** `DELETE /api/grants/{id}` requires both `ACCESS_MANAGE` and holding every permission in the grant's role through grants (`Access.grantedAt`).
4. **Role update & last admin:** `PUT /api/roles/{id}` requires `ORG_MANAGE` org-wide, holding any added permissions via grants (`grantedAt(actor, null)`), and refuses with `409` if removing `ORG_MANAGE` would leave zero active organisation admins.
5. **CSRF & cookie security:** `GET /api/csrf` issues `XSRF-TOKEN` (`SameSite=Lax`, `Secure` controlled by `COOKIE_SECURE`); security `401`/`403` and request-shape errors (`400`, `405`, `415`) return `ProblemDetail`.
6. **Status codes:** creates return `201` with `Location` and `{ "id": "..." }`; no-body writes return `204`; `PUT /api/roles/{id}` returns `200` `RoleView`.
7. **Email uniqueness:** emails are unique across all organisations (global). A duplicate-email `409` therefore tells an organisation admin that the address exists in another organisation (design 8.1 ruling).
8. **Sign-in limits:** `POST /api/session` answers `400` for a password longer than 1024 characters and `429` when too many attempts hit the same normalised email or the server is saturated with password hashing. An email with control or non-ASCII characters is a failed sign-in (generic `401`, counted against the throttle). Sign-in and sign-out are not written to the activity log.
