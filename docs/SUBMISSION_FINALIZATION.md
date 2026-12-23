# DialyCore submission finalization

Branch `chore/submission-readiness-claude`, started from `feature/full-compose-integration` at `7f3e9cf` (PR #5 merged 23 December 2026). Deadline: 26 December 2026.

Status values: **DONE**, **IN PROGRESS**, **BLOCKED**, **DEFERRED**, **TODO**. DONE requires the evidence column to name something that ran.

## Baseline assessment (23 December 2026)

What holds up, from source review (not yet re-tested on this branch):

- Explicit DENY overrides win over role grants (`IdentityRepository.permissions`).
- Each business service re-reads the caller's live permissions from Identity on every request (`CurrentStaffFilter`).
- Room capacity is counted under a table lock inside the booking transaction.
- Scheduling, Orders, Laboratory and Treatment record idempotency claims in the same transaction as the write.
- Signed treatment sheets are locked by revision and `signed_at`.
- Each service owns its database.

Gaps found:

| ID | Finding | Impact |
|---|---|---|
| G1 | No staff, role or permission management API. `identity.staff.manage` protects no endpoint. | The administrator demo step cannot be shown. |
| G2 | No audit search or read API. Central Audit only ingests. | Audit history cannot be reviewed through the application. |
| G3 | Only Treatment (and Reporting reads) deliver to central Audit. Patient, Scheduling, Orders, Laboratory and Identity keep local audit rows. | Central audit history is partial. |
| G4 | Root `README.md` and `REPO_STRUCTURE.md` describe only the legacy FastAPI application. | A reviewer cannot find or run the microservices system. |
| G5 | Patient reactivation is refused pending a review workflow. | Deactivation works; reactivation does not. |
| G6 | No login rate limiting or account lockout. | Acceptable only on loopback. |

## Checklist

| ID | Task | Status | Evidence |
|---|---|---|---|
| P0 | Verify PR #5 merge, dedicated worktree and branch | DONE | GitHub API: merged, merge commit `7f3e9cf`; `git rev-parse` matches origin |
| P1 | Repository audit and this baseline | DONE | Table above |
| R1 | Durable receipts for temporary Reporting grants; verified cleanup; recovery; revoke command | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R2 | Revoke sessions created by the tooling | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R3 | Safe, repeatable outage tests on a disposable project only | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R4 | Repeatable concurrent primary-access test on a dedicated patient | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R5 | Permission name in provisioning audit rows | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R6 | Positive synthetic-environment marker; refuse writes without it | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R7 | Shared identity verification for seeder and RBAC | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| R8 | Documentation order, handoff file count, stale CI branch trigger | DONE | Guide reordered, handoff count corrected, trigger removed |
| T1 | Idempotency integration tests (repeat, conflict, concurrent, restart) | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23 |
| T2 | CI: run seeding and provisioning against an isolated stack; watch `backend/generate_demo_data.py` | DONE | `integration_check.py` passed on isolated project `dialycore-itest`, 2026-12-23. The CI job has not run yet (needs a push) |
| T3 | Maven, Python, frontend, Compose validation | DONE | Maven `BUILD SUCCESS`, 70 tests; Python 23 tests; frontend typecheck and build; Compose config; Identity and Patient migrations applied to PostgreSQL 16 |
| F1 | Frontend review | DONE | Typecheck and build pass, `npm audit` 0 vulnerabilities. No lint script exists. Browser workflows not re-run on this branch |
| D1 | Docker and deployment review | DONE | Added restart policies; `compose config` shows 19 services, one loopback port, 7 volumes |
| C1 | Repository cleanup and secret scan | DONE | Only `.env.example` templates tracked; key and token patterns and TODO markers: no matches; release check passed |
| M1 | README and documentation set | DONE | README rewritten; architecture, database, API, security, deployment, testing and legacy pages added |
| M2 | Demonstration procedure | IN PROGRESS | `DEMONSTRATION.md` written; the steps are not yet rehearsed on this branch |
| G2 | Read-only audit search API (named by the approved contract) | DEFERRED | Needs a decision on which account may hold `audit.read` |
| G1 | Staff administration API | DEFERRED | No approved routes; large new surface close to the deadline |
| G3 | Audit delivery from the remaining services | DEFERRED | Needs a worker and workload credential per service |
| G5, G6 | Reactivation workflow, login throttling | DEFERRED | Documented limitations |
