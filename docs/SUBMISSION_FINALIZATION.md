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
| T2 | CI: run seeding and provisioning against an isolated stack; watch `backend/generate_demo_data.py` | DONE | `integration_check.py` passed locally and in CI: all three jobs of the PR #6 run passed |
| T3 | Maven, Python, frontend, Compose validation | DONE | Maven `BUILD SUCCESS` with the new identity tests; Python 23 tests; frontend typecheck and build |
| F1 | Frontend review | DONE | Typecheck and build pass, `npm audit` 0 vulnerabilities. No lint script exists. Browser workflows not re-run on this branch |
| D1 | Docker and deployment review | DONE | Added restart policies; `compose config` shows 19 services, one loopback port, 7 volumes |
| C1 | Repository cleanup and secret scan | DONE | Only `.env.example` templates tracked; key and token patterns and TODO markers: no matches; release check passed |
| M1 | README and documentation set | DONE | README rewritten; architecture, database, API, security, deployment, testing and legacy pages added |
| M2 | Demonstration procedure | DONE | 30 of 30 automated browser steps, including administration and audit. Not timed with a presenter |
| G2 | Read-only audit search API (named by the approved contract) | DONE | `integration_check.py` and 30 of 30 browser steps passed on `dialycore-itest2`, 2026-12-24. No export or integrity verification; `audit.read` has no role default |
| G1 | Staff administration API | DONE | `integration_check.py` and 30 of 30 browser steps passed on `dialycore-itest2`, 2026-12-24. Permissions and activation only: no account creation or password reset |
| G3 | Audit delivery from the remaining services | DEFERRED | Needs a worker and workload credential per service |
| G5, G6 | Reactivation workflow, login throttling | DEFERRED | Documented limitations |
| G6 | Sign-in throttling | DONE | Unit tests and `integration_check.py` |
| G5 | Patient reactivation | DEFERRED | Needs an approved review workflow |

## Academic package outside this repository

| Deliverable | Status |
|---|---|
| Single PDF: cover page, then GitHub and video links on page two, then documentation | Not prepared here |
| Revised Phase 1 feature list in the PDF | Source: [FEATURE_LIST.md](FEATURE_LIST.md); compare with the Phase 1 submission |
| About 20-minute video (2 introduction, 7 documentation, 6 implementation, 5 Docker Desktop) | Not recorded |
| Public video link | Does not exist yet |

## Review build (25 December 2026)

Branch `feature/review-build` adds staff account management, patient statuses, the Doctor's Order sheet, the day
schedule, professional synthetic identifiers and a loader for a full synthetic unit. It runs as a separate stack
on port 3100 on port 3100. The **owner approved it on 25 December 2026**; merge to `main` only after Linux CI passes. Features, evidence, limitations
and launch commands are in [REVIEW_BUILD.md](REVIEW_BUILD.md).
