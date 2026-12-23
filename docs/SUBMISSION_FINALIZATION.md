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
| R1 | Durable receipts for temporary Reporting grants; verified cleanup; recovery; revoke command | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R2 | Revoke sessions created by the tooling | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R3 | Safe, repeatable outage tests on a disposable project only | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R4 | Repeatable concurrent primary-access test on a dedicated patient | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R5 | Permission name in provisioning audit rows | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R6 | Positive synthetic-environment marker; refuse writes without it | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R7 | Shared identity verification for seeder and RBAC | IN PROGRESS | Implemented; unit tests pass (23); not yet run against a stack |
| R8 | Documentation order, handoff file count, stale CI branch trigger | DONE | Guide reordered, handoff count corrected, trigger removed |
| T1 | Idempotency integration tests (repeat, conflict, concurrent, restart) | IN PROGRESS | `integration_check.py` and CI job written; not yet run |
| T2 | CI: run seeding and provisioning against an isolated stack; watch `backend/generate_demo_data.py` | IN PROGRESS | `integration_check.py` and CI job written; not yet run |
| T3 | Maven, Python, frontend, Compose validation | TODO | |
| F1 | Frontend review | TODO | |
| D1 | Docker and deployment review | TODO | |
| C1 | Repository cleanup and secret scan | TODO | |
| M1 | README and documentation set | TODO | |
| M2 | Demonstration procedure | TODO | |
| G2 | Read-only audit search API (named by the approved contract) | TODO | Attempted if the items above are complete |
| G1 | Staff administration API | DEFERRED | No approved routes; large new surface close to the deadline |
| G3 | Audit delivery from the remaining services | DEFERRED | Needs a worker and workload credential per service |
| G5, G6 | Reactivation workflow, login throttling | DEFERRED | Documented limitations |
