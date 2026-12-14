# Plan 1 (Access) status

Updated: Sun 2026-12-13 23:54 IST (18:24 UTC). Source: `.superpowers/sdd/2026-12-13-plan-1-access/progress.md`, git log on `plan-1-access` (`77e3952`), and full test runs.

**Complete: 9 of 9 tasks (100%) + both minor fix waves (`fix7a`, `fix7b`).** All implementation, per-task reviews, and minor fix waves are merged into `plan-1-access`.

## Task table
| # | Task | Status | Branch / Merge | Verification | Notes |
|---|------|--------|----------------|--------------|-------|
| 1 | Skeleton, DB, errors | complete | `plan-1-access` (`3838933`, `c3a7de2`) | `ModularityTest`, `DatabaseTest`, `ApiErrorsTest` | `shared` open module, `V1__organisations.sql`, ProblemDetail mapping |
| 2 | Orgs, people, activity | complete | `plan-1-access` (`f44f26d`, gate `9e83a37`) | `PeopleTest` (18) | Argon2, email normalization, `ActivityLog` mandatory tx, `People.authenticate` |
| 3 | Sign-in, sessions | complete | `plan-1-task-3-auth` -> `48802a6`, `f5c37a5` | `AuthTest` (17), `CookieSecure*Test` (2), `CookieSettingsTest` (2) | `V3__sessions.sql`, `ActiveAccountFilter`, `LoginAttempts`, `COOKIE_SECURE` |
| 4 | Teams, groups | complete | `plan-1-task-4-groups` -> `30f092f` | `GroupsTest` (13) | `V4__groups.sql`, `MembershipGuard`, unquoted `groups` on PG 16 |
| 5 | Place tree | complete | `plan-1-task-5-tree` -> `7227b83` | `ItemsTest` (7) | `V5__work_items.sql`, recursive `ancestorsAndSelf` (depth cap 64), `ownerOf` |
| 6 | Roles, grants, `Access.can` | complete | `plan-1-task-6-access` -> `546a7fa` | `AccessTest` (12), `OrganisationSetupTest` (3) | `V6__access.sql`, 5 seeded roles, `OrganisationSetup.create` |
| 7a | Grants, role edits, last-admin | complete | `plan-1-task-7a-rules` -> `19ac469`, `fix7a` -> `44b222a` | `GrantsTest` (22), `RolesTest` (8), `LastAdminGuardTest` (11), `ConcurrencyFixesTest` (3) | Advisory xact lock in `LastAdmins`, `Access.grantedAt`, race-safe duplicate/concurrent handling |
| 7b | REST routes & error shapes | complete | `plan-1-task-7b-routes` -> `490efc3`, `fix7b` -> `77e3952` | `RoutesTest` (34) | `PeopleController`, `GroupController`, `ItemController`, `AccessController`, 400/405/415 handlers |
| 8 | Sign-in & Access screens | complete | `plan-1-task-8-web` -> `e6a0256` | Vitest (`4` files, `7` tests), `tsc -p .`, `vite build` | React 19 + Vite 6 + TS SPA in `web/` (`SignIn`, `AccessPage`, `api.ts`) |
| 9 | Packaging & first admin | complete | `plan-1-task-9-packaging` -> `02c1320` | `FirstAdminRunnerTest` (7), Docker Compose E2E at `02c1320` | `Dockerfile`, `docker-compose.yml`, `compose.dev.yml`, `.env.example`, `README.md` |

## Latest verification (at `plan-1-access` HEAD `77e3952`)
- **Server (`server/`):** `.\mvnw.cmd -B test` (Java 25, Testcontainers PG 16.16) — **162/162 passed** (0 failures, 0 errors, 0 skipped), `BUILD SUCCESS`.
- **Web (`web/`):** `npm test` — **4 test files / 7 tests passed**; `npm run build` (`tsc -p . && vite build`) — **passed** (`dist/assets/index-BumHvnd9.js`).

## Remaining closing items & carry-forwards
- **Branch landing & cleanup:** Merge `plan-1-access` into `main` (currently `main` is at `617061d`) and clean up the temporary task worktrees/branches under `scratchpad/wt/*`.
- **Optional post-7b Docker E2E re-check:** The earlier Docker Compose E2E smoke test ran at `02c1320` (before Tasks 7a/7b and `fix7a`/`fix7b` merged). Re-running `docker compose up -d --build` verifies the built SPA against the live Task 7b REST routes.
- **Open policy confirmations (running on plan defaults, see `docs/architecture/plan-1-access-design.md` §8):**
  - Global (org-less) email lookup in `People.authenticate` and global email uniqueness (`409` across orgs).
  - Sign-in, sign-out, and failed sign-in attempts not written to `activity`.
  - Directory reads (`GET /api/people`, `/api/groups`, `/api/roles`) open to any signed-in member of the organisation.
  - Team leads not automatically added as team members.
- **Deferred technical items for Plan 2+:**
  - Frontend: mid-session `401` redirect to Sign-In, double-click / stale-reload guards in `AccessPage`, item-picker UI (`App.tsx` currently passes `itemId={null}`), SPA deep-link fallback routing, and screens for People/Groups/Items/Roles management.
  - Backend: set-based `Access.viewable(actor)` for `GET /api/items`, `CookieCsrfTokenRepository` cookie customizer for `COOKIE_SECURE=false`, `LoginAttempts` eviction/per-IP throttle, and `Access.can` active-person check for non-HTTP callers.
- **Next roadmap plans (not started):** Plan 2 (item types, workflows, work items, activity history), Plan 3 (work logs, daily report, challenge/decline; pilot), Plan 4 (team/weekly/monthly reports), Plan 5 (meetings & tickets), Plan 6 (planning & Gantt).
