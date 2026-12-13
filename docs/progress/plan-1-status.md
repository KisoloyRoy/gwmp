# Plan 1 (Access) status

Generated: Sun 2026-12-13 20:36 IST (15:06 UTC). Source: ledger, progress lines, git log. Forecasts are ESTIMATES.

**Complete: 1 of 9 tasks (11%).** Task 2 implemented, review running (counted as 0.8 below).
Weighted estimate: weights by expected effort (T1 1, T2 1, T3 1.5, T4 1, T5 1.5, T6 2, T7 2, T8 1.5, T9 1 = 12.5).
Done = T1 (1.0) + T2 at 0.8 (implemented, unreviewed, 0.8) = 1.8 / 12.5 = about 14%. The weights are my judgment, not measured.

## Task table
| # | Task | Status | Model | Branch | Commits | Review | Fix rounds | Elapsed | Open findings |
|---|------|--------|-------|--------|---------|--------|-----------|---------|---------------|
| 1 | Skeleton, DB, errors | complete | sonnet | plan-1-access | 3838933, c3a7de2 | spec ok; 1 Important (session schema) fixed | 1 | impl ~9 min, review ~2-3, fix ~2 | 3 minors deferred (pom blocks, compose port 5432, UTC default) |
| 2 | Orgs, people, activity | in review | sonnet | plan-1-access | f44f26d | sonnet reviewer a74700d44cc4f59a4 dispatched 20:35 | 0 so far | impl ~3.5 min (20:31 to 20:35) | none yet; notes for T3 (PasswordEncoder in people/internal, Fixtures import, spring_session noise) |
| 3 | Sign-in, sessions | not started | planned haiku | not created | - | - | - | - | needs V3__sessions.sql; XSRF cookie on first GET |
| 4 | Teams, groups | not started | planned haiku | not created | - | - | - | - | must use People.get, not people table |
| 5 | Place tree | not started | planned haiku | not created | - | - | - | - | add Items.ownerOf |
| 6 | Roles, grants, Access.can | not started (needs 4+5) | TBD | - | - | - | - | - | grants.given_by in V6 |
| 7 | Access mgmt, REST | not started (needs 6) | TBD | - | - | - | - | - | LastAdminGuard; Access.require in controllers |
| 8 | Sign-in/Access screens | in progress | haiku | plan-1-task-8-web | none yet (HEAD = ca9a64c) | - | 0 | started ~20:33; 1 progress line at 20:34 (brief read) | none |
| 9 | Packaging, first admin | not started (needs all) | TBD | - | - | - | - | - | final compose must not expose 5432 |

## Parallel lanes now (20:36)
- Controller: Task 2 review, agent a74700d44cc4f59a4 (sonnet), main checkout.
- Task 8 implementer, agent a8b8b8a8d5eaecb9b (haiku), worktree `.../scratchpad/wt/task8`, branch plan-1-task-8-web. The worktree is clean and has no commits.
- Architect (opus) a05c43f9170193d2d is writing docs/architecture/plan-1-access-design.md. The file does not exist yet. Wave A (T3, 4, 5) is waiting on it.
- This reporter, a58ae30933734b9f0.
- Only 1 worktree besides main exists.

## Observed rates (from git and file timestamps)
- Plan docs committed 19:45. Task 1 brief 20:18, so about 33 min went on pre-flight and setup before the first dispatch.
- T1 implement: 20:18 to 20:27 = 9 min. Review plus fix: 20:27 to 20:30:49 = about 3.5 min total, with the fix itself about 2 min.
- T2 implement: 20:31:32 brief to 20:35:12 = 3.7 min. The review diff was written at 20:35:24.
- Merge overhead: no merge observed yet. Docs commit after T1 took about 15 s.
- No Haiku timings yet. The only Haiku data point is the T8 start.
- Token and turn figures: not recorded in any file.
- Test runs: the full suite takes 1-2 min (T1 report), mostly container start. The T2 suite was 15 tests.
- Fix-round rate so far: 1 of 2 reviewed or finished tasks (T2 review is pending, so this is not final).

## Forecast (estimates, from 20:36)
Critical path: T2 review -> architect doc -> {T3, T4, T5} (T8 runs alongside) -> merges -> T6 -> T7 -> T9.
Longest chain is T6 -> T7 -> T9, with T6 gated by the slower of T4 and T5.

| Case | Assumptions | Core tasks done in | Clock |
|------|-------------|-----------|-------|
| Best | T2 passes first time; architect ready by 20:40; Haiku wave A takes ~10 min plus ~3 min review each; no fixes; merges ~2 min each; T6 ~11 min, T7 ~15, T9 ~11 | ~60 min | ~21:36 |
| Expected | ~50% of tasks need one fix round (+4-5 min each); Haiku about 1.5x Sonnet time; wave A ends ~21:05; T6 ends ~21:30; T7 ends ~22:00; T9 ends ~22:25 | ~110 min | ~22:25 |
| Worst | Haiku fails twice on a task and is escalated to Sonnet (+20 min); T6 and T7 each need 2 fix rounds; Docker slowness doubles test time | ~210 min | ~00:05 |

Separate line, final whole-branch review (Opus) and finishing step: +10 min best, +15 expected, +30 worst. Full completion is then about 21:46 / 22:40 / 00:35.

Assumptions: the user does not intervene, no reboot or Docker/WSL fault, T3/T4/T5/T8 truly run in parallel, one merge at a time. Haiku speed is unverified.
Not included: the user's own approvals, reboots, Docker or WSL problems, and token or quota limits.

## Risks and blockers
- Wave A cannot start until the architect doc exists. Check this first if progress stalls.
- Haiku has produced no output yet. T3 (security) and T5 (tree) are the riskiest tasks to give it. The ledger allows escalation to Sonnet after BLOCKED or 2 failed reviews.
- Merge conflicts among T3, T4, T5, T6 and V-number migrations (V3 sessions, V4 and V5 and V6) if the architect does not pin the migration numbers.
- The T8 branch is based on ca9a64c, so it will need a merge from plan-1-access, with f44f26d and later commits.
- T2 PasswordEncoder is in people/internal, and Modulith may reject injection from T3. Move it to shared if so.
- Docker engine startup was noted "pending" in the ledger. Tests passed at 20:35, so it is working.
- Deferred: compose exposes 5432 with a trivial password. Fix it in T9.
- JAVA_HOME must be Zulu 25 (PATH java is 17), or builds fail. Worktrees need the same.

## Decisions waiting on the user
None found in the files.
