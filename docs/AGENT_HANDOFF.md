# DialyCore — Shared Agent Handoff

**Last verified:** 23 December 2026 (UTC+02:00)  
**Repository:** `WalidAlsafadi/dialycore`  
**Current integration branch:** `feature/full-compose-integration`  
**Target deadline:** 26 December 2026

This is the shared working handoff for ChatGPT, Claude, Codex, and the project owner. Read it before making changes. Update it whenever a milestone is completed, a blocker is found, or an agent is stopping because of a usage limit.

## 1. Rules for using this handoff

- Treat repository state, commit hashes, and GitHub Actions as authoritative. Chat summaries may be stale.
- Before editing, fetch the latest remote refs and verify the branch and commit.
- Keep updates factual. Distinguish local tests, CI tests, real deployment tests, and mocked tests.
- Never put passwords, tokens, private keys, `stack.env` values, or real patient information in this file or in committed logs.
- Use synthetic demonstration data only.
- Do not change clinical rules, permissions, or architecture assumptions without explicit approval.
- Do not merge project work into `main` unless Walid explicitly authorizes it.

## 2. Verified repository state

### Frontend/security milestone — Claude

- Source branch: `feature/frontend-clinical-workflows`
- Final frontend commit: `f8a85c0`
- Pull request: [#4 — Final React staff frontend](https://github.com/WalidAlsafadi/dialycore/pull/4)
- Merged into `feature/full-compose-integration` on 23 December 2026.
- Merge commit: `7d99fd0`
- The merge did **not** target `main`.
- GitHub Actions:
  - Frontend PR Phase 3 run #35: successful.
  - Integration push Phase 3 run #36: successful.
  - [Run #36](https://github.com/WalidAlsafadi/dialycore/actions/runs/51406771405)

The frontend milestone includes patient clinical records, vascular access, treatment events, appointment linking and attendance, account session management, Reporting, dependency fixes, Nginx search-log privacy, Content-Security-Policy, fail-closed sign-out, and removal of the legacy FastAPI app from the production staff image.

Accepted frontend limitations: no idle timeout and no TLS inside the container. Do not describe these as implemented.

### Final demo RBAC milestone — Codex

- Branch: `feature/final-demo-rbac`
- Standalone RBAC checkpoint: `d3395dc`
- Synchronized runtime checkpoint: `594963a`, including integration tip `00f471f` and PR #4.
- Main change: local synthetic-demo account-level permission provisioning and verification.
- GitHub Actions Phase 3 run #34: successful, including Spring tests, demo tooling checks, Compose integration, and opt-in staff/security checks.
- [Run #34](https://github.com/WalidAlsafadi/dialycore/actions/runs/51387762684)

Codex reported that the shared local demo received 14 audited account overrides: six for the nurse and eight for the physician. A repeat inserted zero. The administrator retained Identity-only permission. No role definitions, production defaults, credentials, or workload material were changed.

The shared deployment checks covered clinical records, allergy states, inactive-patient history, vascular access, treatment events, appointment linking, attendance delivery, permission denials, and workload certificate boundaries. Reporting grants used for testing were temporary and were removed afterward. Reporting remains opt-in.

The RBAC branch was synchronized by merging the integration tip into it. The frontend and FastAPI trees exactly match integration. Both Linux Phase 3 jobs passed on the synchronized runtime checkpoint. [Synchronized Phase 3 CI](https://github.com/WalidAlsafadi/dialycore/actions/runs/51425137866)

[#5 — Integrate the final local demo RBAC and synthetic cohort](https://github.com/WalidAlsafadi/dialycore/pull/5) is open against `feature/full-compose-integration` and awaits review.

## 3. Current implementation and architecture

DialyCore is the approved hemodialysis records and treatment workflow project for ASE (ICTS 6302).

The target implementation is Java/Spring Boot microservices deployed with Docker Compose:
- React staff frontend served by Nginx.
- Browser requests use relative `/api` routes through Nginx and Spring Cloud Gateway.
- Discovery/registry and centralized configuration are part of the platform.
- Services own their PostgreSQL databases.
- Inter-service communication uses the approved service APIs.
- The old FastAPI application is a legacy/reference path, not the production staff frontend.

Clinical and security rules:
- Preserve clinical history; use deactivate/archive rather than hard deletion.
- Keep clinical, administrative, and technical auditability.
- Do not invent endpoints, fields, status values, permissions, or unsupported clinical interpretations.
- Backend authorization remains authoritative; frontend permission checks only control visibility.
- Patient-specific ABAC is not implemented.
- Synthetic data only; this is an academic demonstration, not a clinically validated production system.

## 4. Immediate execution plan

### Step 1 — Integrate Codex's RBAC work

**Owner: Codex. Reviewer: ChatGPT.**

1. Fetch the latest `origin/feature/full-compose-integration` (including this handoff-file commit).
2. Rebase or otherwise synchronize `feature/final-demo-rbac` onto that latest integration branch. Preserve both RBAC commits and all nine changed files.
3. Resolve conflicts carefully, especially in `.github/workflows/phase3.yml` and `docs/IMPLEMENTATION_PROGRESS.md`. Do not discard the frontend merge or integration work.
4. Re-run the relevant Python demo tests, RBAC dry-run, Maven/Compose workflow, and staff/security checks.
5. Push the synchronized branch and open a PR targeting `feature/full-compose-integration`, **not** `main`.
6. Do not merge until the PR diff and CI results have been reviewed.

Do not rerun the shared-data fixture check casually: it writes synthetic records to the shared deployment. Inspect its private journal/receipts and current state first. The script is designed to be replay-safe, but the operator must still verify the target deployment and expected data impact.

### Step 2 — Verify integrated RBAC

**Owner: Codex for fixes; ChatGPT for review.**

After the RBAC PR is merged:
- Confirm the expected effective permissions for nurse, physician, and administrator.
- Confirm the administrator remains Identity-only.
- Confirm Reporting is still unassigned unless explicitly enabled.
- Confirm the shared deployment and all required services remain healthy.
- Record the final merge commit and CI run here.

Use the commands and exact options documented in `docs/DEMO_DATA_AND_RBAC.md` after that file has been merged. Start with the documented dry-run. Do not enable Reporting by default.

### Step 3 — Rebuild only the frontend

**Owner: Claude.**

The merged frontend is not automatically live at `http://localhost:3000`. Once the checkout contains the merged frontend and backend, and the unified project is already initialized, follow `frontend/FINAL_DEMO_WALKTHROUGH.md`.

The documented frontend-only commands are:

```powershell
docker build -t dialycore-frontend:latest ./frontend
python -B microservices/scripts/full_stack.py compose up -d --no-build --no-deps frontend
curl.exe -sI http://127.0.0.1:3000/
```

The response headers should include `Content-Security-Policy`. Also verify `http://127.0.0.1:3000/healthz`.

Do not rebuild or recreate the complete 19-container stack for a frontend-only change.

### Step 4 — Real deployment regression and demo rehearsal

**Owner: Claude. Reviewer: ChatGPT.**

Run the final browser regression against the real integrated services, not only a stand-in API. Cover:
- Authentication, sign-out, session revocation, and permission boundaries.
- Patient registration, clinical history, allergy states, and inactive-patient history.
- Vascular access registration, selection, primary access, and historical access.
- Prescription issue/acknowledgment and treatment workflows.
- Complications/interventions and signed-sheet restrictions.
- Appointment linking, attendance delivery, cancellation, and rescheduling behavior.
- Medication and laboratory workflows.
- Reporting only if its separate opt-in grants are enabled.
- Nginx security headers and absence of patient search terms in access logs.

Claude's local browser regression previously passed against a stand-in API. The full A–G workflows were not repeated after the final frontend security changes. Do not present those older results as a final integrated regression.

Use the synthetic accounts and records described in the walkthrough. Do not create uncontrolled records or use real patient data. Record every scenario as **passed**, **failed**, **not run**, or **mocked**.

### Step 5 — Final submission readiness

- Reconcile `docs/IMPLEMENTATION_PROGRESS.md`, `docs/DEMO_DATA_AND_RBAC.md`, `frontend/FRONTEND_HANDOFF.md`, and `frontend/FINAL_DEMO_WALKTHROUGH.md`.
- Make sure the walkthrough matches the actual merged code and actual effective permissions.
- List accepted limitations honestly.
- Confirm final branch, commit, CI status, local deployment status, and reproducible start/demo instructions.
- Prepare the final ASE submission package before 26 December 2026.

## 5. Local environment and data-safety rules

Last reported local snapshot (23 December 2026):
- 19 DialyCore containers were healthy.
- Seven persistent project volumes were in use.
- The user reported approximately 8 GB free disk space.
- Docker Desktop resource use was previously reported at approximately 3.28 GiB RAM in the integration snapshot.
- Claude's approved cleanup removed about 2.3 GB of its temporary test images, test volumes, and temporary folder.

Preserve the current `dialycore` and `dialycore-phase3` project data, all required named database volumes, the production frontend image tag, and shared build cache unless a specific cleanup is inspected and approved.

**Never run these as general cleanup:**

```powershell
docker system prune -a --volumes
docker volume prune
docker compose down -v
```

Do not stop, remove, or recreate all project containers to rebuild the frontend. Prefer the frontend-only procedure above. Check free disk space before large installs or image builds.

## 6. Agent responsibilities

| Agent | Primary responsibility | Avoid |
|---|---|---|
| Claude | Main heavy-work agent for integrated implementation, browser regression, debugging, demo rehearsal, and final technical documentation. | Editing Codex's RBAC branch while Codex is synchronizing it; broad Docker cleanup or full-stack recreation. |
| Codex | Own and synchronize the existing RBAC branch, resolve its integration conflicts, open the RBAC PR, and fix backend/CI issues in its assigned branch. | Uncoordinated frontend edits or changing production/default permissions. |
| ChatGPT | Project coordination, architecture and requirements review, GitHub/CI verification, agent prompts, handoff maintenance, and final submission review. | Claiming local tests were run when only CI or mocked evidence exists. |
| Walid | Approvals for merges, destructive operations, permanent grants, and changes to clinical/business rules. | — |

To prioritize Claude's larger available usage allowance, assign substantial implementation and regression tasks to Claude after the RBAC branch has been synchronized. Keep Codex's current RBAC integration task narrow so two agents do not edit the same files simultaneously.

## 7. Required update format

Append a concise entry below whenever an agent completes a milestone, becomes blocked, or is about to stop.

```markdown
### Agent update — YYYY-MM-DD HH:MM (UTC+02:00)

**Agent:** Claude / Codex / ChatGPT  
**Task:**  
**Branch and commit:**  
**Files changed:**  
**Commands and tests:**  
**Results:** Passed / failed / not run  
**Evidence type:** Real local deployment / GitHub CI / mocked  
**Container, database, or synthetic-data impact:**  
**Known issues or limitations:**  
**Next exact action:**  
**Approval required:** None / specify
```

Do not write vague updates such as "done" or "everything works." Include enough information for another agent to continue without reconstructing the previous chat.

### Agent update — 2026-12-23 22:13 (UTC+02:00)

**Agent** Codex.

**Task and commit** Synchronized `feature/final-demo-rbac` with integration tip `00f471f`. Runtime commit `594963a` preserves the RBAC history, Phase 3 workflow, progress evidence and PR #4. The frontend and FastAPI trees match the integration branch.

**Tests and evidence** Windows Maven `mvn -B -ntp -f microservices/pom.xml verify` passed 70 tests with zero failures, errors or skips. Nine Python demo-tooling tests, the clinical and Reporting RBAC dry-runs, whitespace checks and the public-release scan passed locally. Linux Phase 3 passed both jobs, including P0, the staff Chrome workflow, workload revocation and attendance recovery, Reporting fail-closed behavior and the unified production Nginx Compose workflow. [Linux CI run on the synchronized runtime](https://github.com/WalidAlsafadi/dialycore/actions/runs/51425137866)

**Deployment impact** Synchronization and local testing left shared containers, volumes, synthetic fixtures, credentials and default permission assignments intact. Linux Compose ran in isolated CI.

**PR and next action** Review [PR #5](https://github.com/WalidAlsafadi/dialycore/pull/5), targeting `feature/full-compose-integration`. Merge approval remains with Walid. The shared workstation still needs the frontend-only refresh and integrated browser rehearsal after review. Reporting remains opt-in and patient-specific ABAC remains pending.

### Agent update — 2026-12-23, finalization (UTC+02:00)

**Agent:** Claude, now the primary full-stack agent. This supersedes the role table in section 6 and the Step 1 and 2 plan above; PR #5 is merged as `7f3e9cf`.

**Task:** Submission readiness. Checklist and findings: [SUBMISSION_FINALIZATION.md](SUBMISSION_FINALIZATION.md).

**Branch and commit:** `chore/submission-readiness-claude`, local only, not pushed. Worktree `dialycore-finalize`. Use `git log` for the tip.

**Files changed:** demonstration tooling and new `demo_guard.py` and `integration_check.py`; Identity migration `V15`; Compose project/port parameters and restart policies; `phase3.yml`; README and documentation.

**Commands and tests:** Maven `verify` in `maven:3.9.11-eclipse-temurin-21`: BUILD SUCCESS, 70 tests, 0 failures. Identity and Patient migrations plus the guard, grant, DENY, revoke and audit SQL passed against a throwaway PostgreSQL 16 container. Python tooling tests 23 passed. Frontend typecheck and build passed. `npm audit` 0 vulnerabilities. Compose configuration validated. Release check passed.

**Results:** `integration_check.py` not yet run, so the new guard, grant, session, outage and idempotency paths are unproven against a real stack.

**Evidence type:** Local build, unit tests and a single-database SQL check. No full-stack run.

**Container, database, or synthetic-data impact:** None on the `dialycore` or `dialycore-phase3` projects.

**Known issues or limitations:** An existing deployment must be rebuilt and marked with `demo_guard.py mark --local-demo` before demonstration grants or seeding work again.

**Next exact action:** Run `integration_check.py` against an isolated project (about 4 GB of free Docker memory), or push and open a PR so CI runs it. Fix what it finds, then rehearse [DEMONSTRATION.md](DEMONSTRATION.md). Remaining checklist items: R1 to R7, T1, T2, M2.

**Approval required:** Push of this branch; stopping `dialycore-phase3` if the isolated check runs locally.

### Agent update — 2026-12-23, full-stack check (UTC+02:00)

**Agent:** Claude.

**Task:** Run the isolated integration check.

**Branch and commit:** `chore/submission-readiness-claude`, local only. Code tested: `8e4c382`.

**Files changed:** This document and `SUBMISSION_FINALIZATION.md`.

**Commands and tests:** `DIALYCORE_PROJECT=dialycore-itest DIALYCORE_FRONTEND_PORT=3100 python -B microservices/scripts/integration_check.py <home>/.dialycore-itest/config`, with `JAVA_HOME` set.

**Results:** Passed, exit 0, first run. Seeding and replay with no new writes; grant, explicit deny and revoke; concurrent primary access; Scheduling outage; reporting with temporary grants removed; interrupted-grant recovery; same-key idempotency for rooms, treatment sheets, medical conditions, prescriptions and laboratory investigations; rollback and restart. This supersedes the "not yet run" notes above.

**Evidence type:** Full stack, local Docker Desktop on Windows. Not CI.

**Container, database, or synthetic-data impact:** `dialycore-itest` containers are stopped; its 7 volumes, its images and its configuration directory are kept. `dialycore-phase3` was stopped with the user's approval and restarted; all 7 containers are healthy. Starting all seven at once made four exit because Config Server was not ready; they were then started in order. `dialycore` stayed at 19 healthy.

**Known issues or limitations:** CI and browser workflows have not run on this branch. The demonstration has not been rehearsed.

**Next exact action:** Push the branch and open a PR so CI runs, then rehearse [DEMONSTRATION.md](DEMONSTRATION.md) (M2).

**Approval required:** Push and PR.

### Agent update — 2026-12-24, rehearsal (UTC+02:00)

**Agent:** Claude.

**Task:** Confirm CI after PR #6 and rehearse the demonstration.

**Branch and commit:** PR #6 merged as `55ad480`. This update is a local commit on `chore/submission-readiness-claude`, not pushed.

**Files changed:** `frontend/FINAL_DEMO_WALKTHROUGH.md`, this document and `SUBMISSION_FINALIZATION.md`.

**Commands and tests:** A temporary Playwright script, not committed, drove headless Chrome through walkthrough parts 2 to 8 on `http://127.0.0.1:3100`.

**Results:** 26 of 26 steps passed with no 5xx responses. Earlier runs failed because only `--reporting` grants had been applied (operator error) and because of script selectors. The walkthrough now states both traps. PR #6 CI: all jobs passed. For CI on the merged commit, check the GitHub run `51447609946`.

**Evidence type:** Automated browser run on local Docker Desktop. Not a timed rehearsal by a person; medication discontinuation not exercised.

**Container, database, or synthetic-data impact:** Synthetic records added to `dialycore-itest`; its grants were revoked, it is stopped and its volumes kept. `dialycore-phase3` stopped and restarted, 7 healthy. `dialycore` untouched, 19 healthy.

**Known issues or limitations:** As listed in the checklist. The `dialycore` deployment still runs the older build.

**Next exact action:** Owner decides on rebuilding `dialycore` and which branch is submitted.

**Approval required:** Push of this documentation commit; any merge to `main`; rebuilding `dialycore`.

### Agent update — 2026-12-24, administration, audit history and throttling (UTC+02:00)

**Agent:** Claude.

**Task:** Close the demonstration gaps. The owner asked for work until submission-ready without further approvals.

**Branch and commit:** `feature/staff-admin-audit`, from `chore/submission-readiness-claude`. Use `git log` for the tip.

**Files changed:** Identity (`V16`, `StaffDirectory*`, `LoginThrottle`), Audit (`AuditSearch*`), Gateway (`AuditRoutes`, `/api/audit/**`), `compose.audit.yml`, frontend Staff and Audit screens, `integration_check.py`, documentation.

**Design decisions:** `GET /api/audit/events` and `audit.read` come from the approved contract; no role holds it. The `/api/identity/staff*` routes are new and use the existing `identity.staff.manage`. Nobody can change their own account. No account creation, because the synthetic guard requires exactly the three demonstration accounts.

**Commands and tests:** Maven `verify`: BUILD SUCCESS. Python tooling 23 passed. Frontend typecheck and build passed. `integration_check.py` passed on project `dialycore-itest2`. Temporary Playwright rehearsal: 30 of 30.

**Results:** All passed. CI has not run on this branch; it runs when a pull request is opened.

**Evidence type:** Local Docker Desktop.

**Container, database, or synthetic-data impact:** `dialycore-itest2` stopped, grants revoked, volumes kept. `dialycore-phase3` paused and restarted, 7 healthy. `dialycore` untouched, 19 healthy.

**Known issues or limitations:** Central audit coverage is partial. Reactivation of patients is not built.

**Next exact action:** Open the pull request into `feature/full-compose-integration`, confirm CI, merge, then decide about `main`.

**Approval required:** Merge to `main`; rebuilding `dialycore`; deleting test volumes.

### Agent update — 2026-12-24, final public release cleanup (UTC+02:00)

**Agent:** Claude. **Branch:** `chore/final-public-release`, from `phase-3-spring-microservices` (`9170068`).

**Recovery checkpoint:** annotated tag `pre-release-cleanup` at `9170068`.

**Removed:** `infra/scripts/init_db.sh` and `seed_db.sh` (identical, unreferenced); `docs/public-release.md` (private-to-public export procedure, no longer applicable); `docs/db/schema.sql` (comments only); root `package-lock.json` (no packages).

**Kept on purpose:** the FastAPI application, its Compose files, `Dockerfile` and `render.yaml`. The submission specification requires its nine tests, the approved contract protects it as the fallback, and `dialycore.vercel.app` runs on it. The two-service academic stack is kept as the course minimum.

**Dependencies:** `python-jose` (critical, no fix) replaced by PyJWT. Tomcat 11.0.29, HttpClient5 5.6.4, HttpCore5 5.4.3, HttpClient 4.5.14 and Guava 33.7.2 pinned. OSV reported no advisories for the 243 Java dependencies afterwards; `pip-audit` and `npm audit` reported none. Container base images were not scanned.

**Local verification:** Maven `verify` passed; 23 tooling tests; 9 FastAPI tests; frontend typecheck and both builds; three Compose files validate; public-release scan passed.

**Local `dialycore` deployment:** 19 of 19 containers healthy on the pre-cleanup images (same application code). Row counts unchanged apart from migrations `V15` and `V16`. Database dumps are outside the repository in the user profile. The deployment is not marked synthetic. A rebuild failed because Docker Desktop's registry proxy refused connections.

**Next exact action:** Open the pull request to `main`, wait for CI, merge, verify `main`, tag `v1.0.0-academic`.

### 2026-12-25 — original interface restored on the staff application

**Branch:** `feature/restore-original-ui`, from `chore/final-public-release` (PR #7).

**Why:** the owner rejected the replacement staff interface. PR #7 must not be merged without this change.

**Changed:** frontend only. Sign-in, header, dashboard, patient table and patient file follow commit `ccc0761`; see `docs/UI_RESTORATION.md`, including what could not be restored and why. `staff-browser-check.mjs` follows the new labels.

**Verified:** typecheck, both builds, browser check and per-role screenshots against the isolated `dialycore-itest2` stack; dashboard figures matched SQL.

**Local state:** the running `dialycore` frontend is still the old image. `dialycore-itest2` backend and a `dialycore-ui-preview` container (port 3101) were used for testing.

**CI:** all jobs passed on `4b43835` (same code as the branch head; later commits change only documentation and images).

**Next exact action:** owner reviews `docs/UI_RESTORATION.md`. Do not merge or rebuild the shared deployment before that. After approval: merge this branch into PR #7, merge to `main`, verify and tag `v1.0.0-academic`.

## Review build (25 December 2026)

Branch `feature/review-build` adds staff account management, patient statuses, the Doctor's Order sheet, the day
schedule, professional synthetic identifiers and a loader for a full synthetic unit. It runs as a separate stack
on port 3100 on port 3100. The **owner approved it on 25 December 2026**; merge to `main` only after Linux CI passes. Features, evidence, limitations
and launch commands are in [REVIEW_BUILD.md](REVIEW_BUILD.md).
