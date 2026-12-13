# Plan 1 database: sign-in, organisation, people, access

Scope: the PostgreSQL 16 schema introduced by Plan 1 (`docs/superpowers/plans/2026-12-13-plan-1-access.md`), with the ledger rulings applied (they override the plan): email globally unique, `activity.actor_id` nullable, `grants.given_by`, `LoginAttempts` in memory so no table.

Status legend:
- Only `V1__organisations.sql` is built. V2 to V6 are designed, not yet written.
- Anything marked "(proposed)" is not stated in the plan. It is a suggestion to confirm when the migration is written. Everything unmarked comes from the plan or the rulings.

## 1. Overview and multi-tenancy rule

| Migration | Creates | Task |
| --- | --- | --- |
| V1 `V1__organisations.sql` (built) | `organisations` | 1 |
| V2 `V2__people.sql` | `people`, `activity` | 2 |
| V3 `V3__sessions.sql` | Spring Session JDBC tables | 3 |
| V4 `V4__groups.sql` | `groups`, group membership (name proposed) | 4 |
| V5 `V5__work_items.sql` | `work_items` | 5 |
| V6 `V6__access.sql` | `roles`, `grants` | 6 |

Rules that apply to every table:

- **Multi-tenancy.** Every table except `organisations` and the Spring Session tables has `org_id uuid not null`, and every query filters by it. A valid id from another organisation must answer 404, never data.
- **Flyway only.** Schema changes are Flyway migrations. Hibernate runs with `spring.jpa.hibernate.ddl-auto=validate`, so it never creates or alters tables.
- **Activity in the same transaction.** Every write records a row in `activity` inside the same transaction.
- **Test hygiene.** `IntegrationTest` empties all public tables before each test, except the Flyway history and `spring_session*`.
- **Types.** Ids are `uuid`. Instants are `timestamptz`. Text is `text`. The only column default stated in the plan beyond V1 is none; `gen_random_uuid()` as the id default on later tables follows V1 and is (proposed).

## 2. ER diagram

```mermaid
erDiagram
    organisations ||--o{ people : "has"
    organisations ||--o{ activity : "has"
    organisations ||--o{ groups : "has"
    organisations ||--o{ group_members : "has (proposed name)"
    organisations ||--o{ work_items : "has"
    organisations ||--o{ roles : "has"
    organisations ||--o{ grants : "has"

    people |o--o{ people : "manager_id"
    people |o--o{ activity : "actor_id (nullable)"
    people ||--o{ groups : "leads (lead_id)"
    people ||--o{ group_members : "is member"
    groups ||--o{ group_members : "has members"
    work_items |o--o{ work_items : "parent_id"
    people |o--o{ work_items : "owner_id"
    roles ||--o{ grants : "role_id"
    people |o--o{ grants : "person_id (xor group_id)"
    groups |o--o{ grants : "group_id (xor person_id)"
    work_items |o--o{ grants : "item_id (null = whole org)"
    people ||--o{ grants : "given_by"

    organisations {
        uuid id PK
        text name
        text time_zone "default Asia/Kolkata"
        jsonb features "default {}"
        timestamptz created_at
    }
    people {
        uuid id PK
        uuid org_id FK
        text name
        text email UK "trimmed, lower-cased, global"
        text password_hash "Argon2"
        uuid manager_id FK "nullable"
        boolean active
    }
    activity {
        uuid id PK
        uuid org_id FK
        uuid actor_id FK "nullable"
        text entity
        uuid entity_id
        text action
        jsonb before
        jsonb after
        timestamptz at
    }
    spring_session {
        char36 primary_id PK "Spring-defined, no org_id"
        char36 session_id UK
        bigint creation_time
        bigint last_access_time
        int max_inactive_interval
        bigint expiry_time
        varchar principal_name
    }
    spring_session_attributes {
        char36 session_primary_id PK,FK
        varchar attribute_name PK
        bytea attribute_bytes
    }
    groups {
        uuid id PK
        uuid org_id FK
        text name
        text kind "TEAM or CUSTOM"
        uuid lead_id FK "required for TEAM"
    }
    group_members {
        uuid org_id FK "name proposed"
        uuid group_id PK,FK
        uuid person_id PK,FK
    }
    work_items {
        uuid id PK
        uuid org_id FK
        uuid parent_id FK "nullable"
        text title
        uuid owner_id FK "nullable"
    }
    roles {
        uuid id PK
        uuid org_id FK
        text name
        text_array permissions "text[]"
    }
    grants {
        uuid id PK
        uuid org_id FK
        uuid role_id FK
        uuid person_id FK "nullable"
        uuid group_id FK "nullable"
        uuid item_id FK "nullable"
        uuid given_by FK "not null"
    }

    spring_session ||--o{ spring_session_attributes : "session_primary_id"
```

Notes on the diagram:
- Column lists beyond what the plan states are (proposed) in detail; see each table section. The nullable columns shown follow the plan (`manager_id`, `parent_id`, `owner_id`, `person_id`, `group_id`, `item_id`) and the ruling (`actor_id`).
- `groups` is a reserved word in newer PostgreSQL releases (`GROUPS` in window frames), so the table name must be double-quoted or the plan's name must be renamed. This is a flag, not a plan fact; a rename such as `people_groups` would be (proposed).
- `kind` is stored as text holding the `Groups.Kind` enum name (proposed).
- The Spring Session tables are shown for completeness. They carry no `org_id` and have no foreign keys to Plan 1 tables; the link is only by value (`principal_name` holds the sign-in principal).

## 3. Tables

### 3.1 organisations

- **Purpose:** The tenant. Owns every other record. Holds time zone and enabled features.
- **Migration:** V1 (built). **Owner module:** `people` (`Organisations.create(String name): UUID`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` | PK |
| name | text | no | | |
| time_zone | text | no | `'Asia/Kolkata'` | |
| features | jsonb | no | `'{}'` | Enabled features |
| created_at | timestamptz | no | `now()` | |

- **Keys:** PK `id`. No `org_id` (it is the tenant root).
- **Indexes:** none beyond the PK.

### 3.2 people

- **Purpose:** A person who can sign in. Holds the credentials and the optional manager link.
- **Migration:** V2. **Owner module:** `people` (`People`, `DeactivationGuard`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| name | text | no | | |
| email | text | no | | Stored trimmed and lower-cased; globally unique (ruling) |
| password_hash | text | no | | Argon2 (BouncyCastle). Never returned or logged. Passwords need at least 12 characters |
| manager_id | uuid | yes | | Self FK to `people(id)` (FK is proposed; the plan names the column only) |
| active | boolean | no | `true` (proposed) | Deactivation sets false; the next request is refused |

- **Keys:** PK `id`. Unique on `email`. Because sign-in has no organisation input, email must be unique across all organisations, not per organisation (ruling). Uniqueness is on the trimmed, lower-cased value, so `" ANN@A.test "` and `ann@a.test` are one person. The service normalises before storing; a check `email = lower(btrim(email))` is (proposed) as a safety net.
- **Indexes (proposed):** `people_org_idx` on `(org_id)`; `people_manager_idx` on `(manager_id)`. The unique constraint on `email` already serves sign-in lookup.

### 3.3 activity

- **Purpose:** Append-only log of every change: who, what, old and new value, when. Written in the same transaction as the change.
- **Migration:** V2. **Owner module:** `activity` (`ActivityLog.record(...)`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| actor_id | uuid | yes | | Nullable by ruling: organisation creation and system writes have no actor. FK to `people(id)` is (proposed) |
| entity | text | no | | Kind of record, for example `person` |
| entity_id | uuid | no | | Id of the changed record |
| action | text | no | | |
| before | jsonb | yes (proposed) | | Null on create |
| after | jsonb | yes (proposed) | | Null on delete. Never holds a password or hash (ruling) |
| at | timestamptz | no | `now()` (proposed) | |

- **Keys:** PK `id`. No unique constraints.
- **Indexes (proposed):** `activity_entity_idx` on `(org_id, entity, entity_id, at)` for history of one record; `activity_actor_idx` on `(org_id, actor_id, at)`.
- **Note:** `before` and `after` are reserved-ish words in SQL but are accepted as column names in PostgreSQL; quote if the driver complains.

### 3.4 Spring Session tables (`spring_session`, `spring_session_attributes`)

- **Purpose:** Server-side sessions for sign-in (12-hour timeout; cookie HttpOnly, Secure, SameSite=Lax).
- **Migration:** V3. **Owner module:** `auth` (configuration only; the tables belong to Spring Session JDBC).
- **Definition:** Spring-defined. V3 should carry the standard PostgreSQL schema shipped with Spring Session JDBC (`schema-postgresql.sql`), copied verbatim; the column list in the diagram follows that standard schema and should be checked against the version in use.
- **No `org_id`**, by design: an exception to the multi-tenancy rule. Isolation holds because the session only stores the principal, and every request resolves the actor (organisation and person) from the active person row.
- **Indexes:** the standard schema creates `spring_session_ix1` (unique, `session_id`), `spring_session_ix2` (`expiry_time`), `spring_session_ix3` (`principal_name`).
- Not stored here: login-attempt counts. `LoginAttempts` is in memory (ruling: five failures per email in 15 minutes give 429; lost on restart and not shared across nodes).

### 3.5 groups

- **Purpose:** A set of people. A team is a group of kind TEAM with a lead; CUSTOM groups have no required lead.
- **Migration:** V4. **Owner module:** `groups` (`Groups.create/addMember/removeMember/of`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| name | text | no | | |
| kind | text | no | | `TEAM` or `CUSTOM`; a `check (kind in ('TEAM','CUSTOM'))` is (proposed) |
| lead_id | uuid | yes | | FK to `people(id)` (proposed). Required when kind is TEAM (enforced in `Groups.create`; a `check (kind <> 'TEAM' or lead_id is not null)` is proposed) |

- **Keys:** PK `id`. Unique `(org_id, name)` is (proposed).
- **Indexes (proposed):** `groups_org_idx` on `(org_id)`; `groups_lead_idx` on `(org_id, lead_id)`.
- **Cross-org safety:** the lead and members must belong to the same organisation. The plan verifies this through `People.get` (answers NOT_FOUND), not by joining the people table from `groups`. Composite FKs `(org_id, id)` are an optional DB-level backstop (proposed).

### 3.6 group_members (name proposed)

- **Purpose:** Which people are in which group. The plan does not name this table; it is implied by `Groups.addMember`, `removeMember` and `Groups.of(actor, personId)`. Adding an existing member is a no-op.
- **Migration:** V4. **Owner module:** `groups`.

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| org_id | uuid | no | | Required by the tenancy rule |
| group_id | uuid | no | | FK to `groups(id)` (proposed), `on delete cascade` (proposed) |
| person_id | uuid | no | | FK to `people(id)` (proposed) |

All columns here are (proposed).

- **Keys:** PK `(group_id, person_id)` (proposed); this makes the repeat-add a no-op via `on conflict do nothing`.
- **Indexes (proposed):** `group_members_person_idx` on `(org_id, person_id)` to answer `Groups.of` quickly.

### 3.7 work_items

- **Purpose:** The smallest form of the place tree: a node with a parent and an optional owner. Grants point at it. Plan 2 adds type, status, dates and effort.
- **Migration:** V5. **Owner module:** `tree` (`Items.create`, `Items.ancestorsAndSelf`, and `Items.ownerOf` added by ledger pre-flight finding so `access` never reads the table).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| parent_id | uuid | yes | | Self FK to `work_items(id)` (FK proposed). Null for a top-level item |
| title | text | no | | |
| owner_id | uuid | yes | | FK to `people(id)` (proposed) |

- **Keys:** PK `id`. No stored path: ancestors come from a recursive query (see section 5). A `check (parent_id <> id)` is (proposed); cycle prevention is by construction (a parent must already exist).
- **Indexes (proposed):** `work_items_parent_idx` on `(org_id, parent_id)`; `work_items_owner_idx` on `(org_id, owner_id)`.

### 3.8 roles

- **Purpose:** A named set of permissions, per organisation. Seeded by `OrganisationSetup` and editable only by `ORG_MANAGE` holders.
- **Migration:** V6. **Owner module:** `access` (`Roles`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| name | text | no | | |
| permissions | text[] | no | `'{}'` (proposed) | Values are `Permission` enum names (below) |

- **Valid values:** `WORK_VIEW`, `WORK_CREATE`, `WORK_EDIT`, `REPORT_APPROVE`, `MONEY_VIEW`, `ACCESS_MANAGE`, `ORG_MANAGE`. A check that every element is one of these is (proposed); the application enforces it through the enum.
- **Keys:** PK `id`. Unique `(org_id, name)` is (proposed) (`Fixtures.roleId(actor, name)` looks roles up by name).
- **Indexes (proposed):** the unique `(org_id, name)` serves lookup.

### 3.9 grants

- **Purpose:** Gives a role to a person or a group at a place in the tree. A grant covers its item and everything below. Permissions only add; there are no deny rules.
- **Migration:** V6. **Owner module:** `access` (`Grants`, read by `Access`).

| Column | Type | Null | Default | Notes |
| --- | --- | --- | --- | --- |
| id | uuid | no | `gen_random_uuid()` (proposed) | PK |
| org_id | uuid | no | | FK to `organisations(id)` |
| role_id | uuid | no | | FK to `roles(id)` (proposed) |
| person_id | uuid | yes | | FK to `people(id)` (proposed) |
| group_id | uuid | yes | | FK to `groups(id)` (proposed) |
| item_id | uuid | yes | | FK to `work_items(id)` (proposed). Null means the whole organisation |
| given_by | uuid | no | | Added by ruling (feeds `GrantView.givenBy`). The seed Admin grant uses the first admin. FK to `people(id)` is (proposed) |

- **Keys:** PK `id`. **Exactly one of `person_id` or `group_id`** is set, per the plan. Enforce in the database with `check ((person_id is null) <> (group_id is null))` (constraint name `grants_one_subject` is proposed). Unique `(org_id, role_id, person_id, group_id, item_id)` is not suitable because of nulls; a pair of partial unique indexes is (proposed) if duplicate grants should be blocked.
- **Indexes (proposed):** `grants_person_idx` on `(org_id, person_id)`; `grants_group_idx` on `(org_id, group_id)`; `grants_item_idx` on `(org_id, item_id)`; `grants_role_idx` on `(role_id)`. A partial index `where item_id is null` (organisation-wide grants) is also useful for the last-admin check.

## 4. Module ownership and read rules

Rule: a module reads and writes only its own tables. Features and other modules use another module's public methods (classes in its top package), never its tables. `ModularityTest` checks the Java boundaries; the table rule is by convention and review.

| Module | Owns tables | Public methods others may call | May read other modules through |
| --- | --- | --- | --- |
| `shared` (open module) | none | `Actor`, `AppException`, `Code`, `ApiErrors` | n/a |
| `activity` | `activity` | `ActivityLog.record` | `shared` |
| `people` | `organisations`, `people` | `Organisations.create`, `People.create/addFirst/get/deactivate`, `DeactivationGuard` (interface) | `activity`, `shared`. Must not depend on `access` |
| `auth` | Spring Session tables (by the library) | `CurrentActor.require`, `/api/session`, `/api/me` | `people` (active-account lookup, credential check) |
| `groups` | `groups`, `group_members` (proposed) | `Groups.create/addMember/removeMember/of` | `people.People.get` (to verify persons), `activity` |
| `tree` | `work_items` | `Items.create/ancestorsAndSelf/ownerOf` | `activity` |
| `access` | `roles`, `grants` | `Access.can/require`, `Grants`, `Roles`, `LastAdminGuard` (implements `people.DeactivationGuard`) | `tree.Items`, `groups.Groups`, `people` (names for `GrantView.who`), `activity` |
| `setup` | none | `OrganisationSetup.create`, `FirstAdminRunner` | `people.Organisations`, `people.People.addFirst`, `access.Roles` and `Grants` to seed |
| `web` | none | REST controllers | call `Access.require`, then the module's public methods |

Table access summary (R = read, W = write, - = no direct access):

| Table | activity | people | auth | groups | tree | access | setup |
| --- | --- | --- | --- | --- | --- | --- | --- |
| organisations | - | R/W | - | - | - | - | - |
| people | - | R/W | - | - | - | - | - |
| activity | R/W | - | - | - | - | - | - |
| spring_session* | - | - | library | - | - | - | - |
| groups, group_members | - | - | - | R/W | - | - | - |
| work_items | - | - | - | - | R/W | - | - |
| roles, grants | - | - | - | - | - | R/W | - |

Others write `activity` only by calling `ActivityLog.record`. The test fixtures (`Fixtures.grantPerson/grantGroup`, `UPDATE work_items SET owner_id`) insert directly; that is test code, not a module.

## 5. How permission resolution walks the data

`Access.can(actor, permission, itemId)` rules from the plan: permissions only add; a grant covers its item and everything below; group grants apply to members; an item's owner has `WORK_VIEW` and `WORK_EDIT` on that item only; a null `itemId` is satisfied only by organisation-wide grants. A person whose organisation differs from the item's gets nothing.

```mermaid
flowchart TD
    Q["Access.can(actor, permission, itemId)"] --> ORG{"item in actor.orgId?<br/>(tree.Items.ownerOf / ancestorsAndSelf, org filtered)"}
    ORG -- "no / unknown" --> DENY["false"]
    ORG -- "yes" --> OWN{"permission is WORK_VIEW or WORK_EDIT<br/>and work_items.owner_id = actor.personId<br/>on this item only?"}
    OWN -- "yes" --> ALLOW["true"]
    OWN -- "no" --> PERSON["people.id = actor.personId"]
    PERSON --> GROUPS["groups.Groups.of(actor, personId)<br/>group_members -> group ids"]
    PERSON --> DIRECT["grants where person_id = actor.personId"]
    GROUPS --> VIAGROUP["grants where group_id in (member groups)"]
    DIRECT --> UNION["candidate grants (org_id = actor.orgId)"]
    VIAGROUP --> UNION
    UNION --> ANCS["tree.Items.ancestorsAndSelf(orgId, itemId)<br/>recursive work_items: self first, root last"]
    ANCS --> MATCH{"grant.item_id is null (whole org)<br/>or grant.item_id in ancestors-and-self?<br/>(null itemId: only item_id is null)"}
    MATCH -- "no" --> DENY
    MATCH -- "yes" --> ROLE["roles.permissions (via grant.role_id)"]
    ROLE --> HAS{"permission in roles.permissions?"}
    HAS -- "yes" --> ALLOW
    HAS -- "no (check next grant)" --> DENY
```

Recursive ancestor query (proposed shape; the plan only says recursive native query, no stored path):

```sql
with recursive up as (
    select id, parent_id, 0 as depth
      from work_items where id = :itemId and org_id = :orgId
    union all
    select w.id, w.parent_id, up.depth + 1
      from work_items w join up on w.id = up.parent_id
     where w.org_id = :orgId
)
select id from up order by depth;
```

Granting is checked with the same walk: `Grants.grant` needs `ACCESS_MANAGE` on the item and every permission contained in the role there ("nobody grants more than they hold"). The last holder of an organisation-wide grant containing `ORG_MANAGE` cannot be revoked or deactivated (`CONFLICT`).

## 6. Seed data per organisation (`OrganisationSetup.create`)

`OrganisationSetup.create(orgName, admin NewPerson): Actor` runs in one transaction. It creates the organisation, the first admin (`People.addFirst`, logged with a null actor), the five roles, and one grant. `FirstAdminRunner` calls it at start when no organisation exists and `ORG_NAME`, `ADMIN_NAME`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` are set.

| Role | WORK_VIEW | WORK_CREATE | WORK_EDIT | REPORT_APPROVE | MONEY_VIEW | ACCESS_MANAGE | ORG_MANAGE |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Admin | yes | yes | yes | yes | yes | yes | yes |
| Project Manager | yes | yes | yes | yes | no | yes | no |
| Team Lead | yes | yes | yes | yes | no | no | no |
| Contributor | yes | yes | yes | no | no | no | no |
| Viewer | yes | no | no | no | no | no | no |

Seed grant: role Admin, `person_id` = the first admin, `group_id` null, `item_id` null (organisation-wide), `given_by` = the first admin (ruling).

Test fixtures use the same path: `Fixtures.org(name)` calls `OrganisationSetup.create`, with admin email `ann@<lower-case name>.test` and password `correct-horse-battery`.

## 7. Later plans (context only, not created in Plan 1)

The spec's Core section implies more tables. None exist in Plan 1, and their shapes are not designed here.

| Plan | Implied tables or changes |
| --- | --- |
| 2 | Item types (name, fields, allowed parents, workflow, kind), workflows with statuses, and the full work item (type, status, dates, effort, custom values) added to `work_items`; activity history screens |
| 3 | Work logs (person, date, hours, note, item or none), daily report, challenge and decline |
| 4 | Team, weekly and monthly reports (saved filters, frozen submitted copies, templates) |
| 5 | Meetings and tickets |
| 6 | Planning and Gantt data |

Every later table follows the same rules: `org_id uuid not null`, every query filtered by it, Flyway migrations only, and activity written in the same transaction. Plan 2 will also extend `work_items` through its own migration rather than editing V5.
