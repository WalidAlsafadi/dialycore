# Frontend handoff (final, branch `feature/frontend-clinical-workflows`)

Scope: React staff mode (`vite --mode staff`, or the production image) through Spring Cloud Gateway with
relative `/api` calls. The default mode (`App.tsx`, FastAPI) is unchanged and still needs FastAPI.
The branch contains the container work (`870a077`) and Reporting (`6982283`).
For a presentation, see [FINAL_DEMO_WALKTHROUGH.md](FINAL_DEMO_WALKTHROUGH.md).
The screens follow the original DialyCore design: see [UI_RESTORATION.md](../docs/UI_RESTORATION.md), which
supersedes the layout descriptions below. APIs and permissions are unchanged.

## Screen inventory

One sign-in, permission-aware navigation (`#/<section>`) and one selected patient shared by all sections.
Permissions only hide controls; every service authorizes every request.

| Screen | Contents | APIs (under `/api`) | Permissions |
|---|---|---|---|
| Sign-in | Username and password; tokens kept in memory only | `identity/login`, `identity/refresh` | none |
| Patients | Search, registration, sheet list | `patients` | `patient.read`, `patient.create` |
| Treatment sheet (under Patients) | Create, measurements, prescription at start, complete, stop, sign and lock | `treatment-sheets[/{id}[/sign]]` | `treatment.read`, `.write`, `.sign` |
| - Appointment and attendance | Link an appointment; delivery state | `schedule-occurrences`, `.../attendance-delivery` | `treatment.write`, `scheduling.read` |
| - Vascular access | Select on a draft; snapshot after start | `vascular-accesses`, sheet `vascularAccessId` | `treatment.access.read`, `.use` |
| - Treatment events | Complications and interventions | `.../complications`, `.../interventions` | `treatment.session-events.read`, `.record` |
| Clinical record | Status and history | `patients/{id}/status`, `status-history` | `patient.lifecycle.read`, `.write` |
| - | Allergies, conditions, surgery, emergency contact | `patients/{id}/allergies`, `allergy-status`, `medical-conditions`, `surgery-history`, `emergency-contact` | `patient.clinical.read`, `.write` |
| - | Vascular access register, end, primary | `vascular-accesses` | `treatment.access.read`, `.approve`, `.manage` |
| Prescriptions | Versions, issue, discontinue, nurse acknowledgment | `prescriptions` | `orders.read`, `.issue`, `.acknowledge` |
| Medications | Catalog and variants; orders, discontinuation, substitution | `medications`, `medication-orders` | `orders.read`, `.issue`, `.catalog.submit`, `.catalog.approve` |
| Scheduling | Rooms, capacity, recurring versions, appointments, outcomes, rescheduling | `schedule-rooms`, `recurring-schedules`, `schedule-occurrences`, `schedule-exceptions` | `scheduling.read`, `.book`, `.outcomes`, `.resources` |
| Laboratory | Investigations, viral serology, cultures; corrections as new versions | `lab-investigations`, `viral-serologies`, `lab-cultures` | `laboratory.*`, `.serology.*`, `.culture.*` |
| Reporting | Patient longitudinal report, monthly statistics, print preparation | `reports/...` | `reporting.patient.read`, `.unit.read`, `.export` |
| Account security (staff name in header) | Active sessions, revoke | `identity/sessions` | any signed-in account |

Central Audit has ingestion endpoints only, so no audit screen exists. Identity has no staff-management API, so an
administrator account sees a "no workspace" notice.

## Important workflows

- **Treatment:** physician issues a prescription; nurse acknowledges that version, creates a sheet, selects a
  vascular access, links the appointment, starts with the issued version (attendance is delivered to Scheduling),
  records events, completes, signs and locks.
- **History is kept:** rescheduling creates a replacement appointment; laboratory corrections add versions; a
  started sheet keeps its prescription and access snapshots.
- **Errors:** 401 returns to sign-in; 403, 409, 422, 500, 503 and 504 show a message (the server's detail when
  present), scrolled into view. A create with an unknown outcome is retried with the same `Idempotency-Key`.

## Production container

Browser -> Nginx (this image) -> `gateway:8088` -> services. The browser only calls relative `/api` paths.

| File | Purpose |
|---|---|
| `frontend/Dockerfile` | Node 22 build (`npm ci`, `--mode staff`, no source maps), then `nginx-unprivileged:1.30-alpine` |
| `frontend/nginx.conf` | SPA fallback, `/api/` proxy, `/healthz` |
| `frontend/.dockerignore` | Keeps `node_modules`, `dist` and `.env*` out of the build context |

- **Container:** listens on **8080** as a non-root user. Health endpoint `/healthz`.
- **Gateway:** service name `gateway`, port 8088, on a shared user-defined Docker network. Nginx resolves the name
  per request through Docker DNS (`127.0.0.11`), so it needs Docker networking. It starts without the Gateway,
  answers 502 while it is down and recovers when it is recreated.
- **Proxy:** the path and query are unchanged, `Authorization` passes through, timeouts are 5 s to connect and
  60 s to read or send, and requests are never retried. No CORS settings: the app and API share an origin.
- **TLS:** none. Publish on loopback only, or terminate TLS in front; sign-in would otherwise travel in clear text.
- **Development:** `npm run dev -- --mode staff` serves port 3000 and proxies `/api` to `127.0.0.1:8088` through
  `vite.config.ts`. Production does not use that file's proxy.

```sh
docker build -t dialycore-frontend ./frontend
docker run --rm dialycore-frontend nginx -t
```

Run `npm ci`, `npm run typecheck`, `npm run build` and `npm run build -- --mode staff` to check the sources.
The integration deployment runs this image as `dialycore-frontend:latest`, so any local build under that name is
what its next restart uses. Tag experiments differently.

Compose service (the backend owns the Compose files; context relative to `microservices/`):

```yaml
frontend:
  build: { context: ../frontend, dockerfile: Dockerfile }
  networks: [backplane]
  depends_on: { gateway: { condition: service_healthy } }
  ports: ["127.0.0.1:3000:8080"]
```

The staff build also emits the unused lazy chunks of the default FastAPI app, because `index.tsx` imports `App`
statically.

### Container verification (Docker Desktop, 2026-12-23)

- `npm ci`, typecheck, default build, staff build and image build passed (93.5 MB image); `nginx -t` passed.
- Without a Gateway: `/`, `/healthz` and a deep path return 200, a missing asset 404, `/api/` 502. No source maps.
- Attached to the `dialycore-fe` network with this branch's backend: sign-in, patient registration, sheet create
  and save, room, booking, attendance and investigation registration (GET, POST, PUT, PATCH); unauthenticated
  request 401; Gateway stopped and then recreated.
- Not tested: the backend's own Compose overlay running this image, or the backend commits newer than this branch.

## Reporting & Analytics (branch `feature/frontend-reporting`)

Screens under `pages/staff/reporting/`, in the "Reporting" workspace (`#/reporting`), loaded on first use.
The selected patient has a "Patient report" link.

| Screen | API | Permission |
|---|---|---|
| Patient longitudinal report, paged by `limit`/`offset` | `GET /api/reports/patients/{id}` | `reporting.patient.read` |
| Result versions, susceptibility, complications, interventions (on request) | `GET .../history/{section}/{parent}[?version=]` | `reporting.patient.read` plus the owner's permission |
| Monthly unit statistics | `GET /api/reports/unit/monthly/{YYYY-MM}` | `reporting.unit.read` |
| Print preparation | `POST .../print` on either report | also `reporting.export` |

There is no `reporting.read` permission. These are granted to the demo nurse only with `full_stack.py start --demo-reporting`.

- Section statuses AVAILABLE, FORBIDDEN, UNAVAILABLE and NOT_IMPLEMENTED are worded differently. Missing values
  read "Not recorded" or "Unavailable", never zero, and chart lines break instead of dropping.
- Charts show stored values only. No rates, percentages, Kt/V, URR or interpretation are calculated.
- Each report and history request is audited by the backend; nothing is shown if the audit is not acknowledged.

**Printing:** "Prepare print" calls the audited endpoint and shows its response without history controls;
"Print / Save as PDF" opens the browser dialog. Printing an unprepared report yields only a notice. No server PDF.

**Limitations**
- The print endpoint returns the summary sections only, so result versions, susceptibility, complications and
  interventions are on screen but not on paper.
- The report has no dialysis prescription versions, no patient demographics (taken from the selected patient record)
  and only a room ID for appointments.
- One `offset` applies to every section; a page of treatments can be short because drafts are excluded.
- Patient-specific access control (ABAC) is not implemented.

**Verification (Docker Desktop, 2026-12-23):** `npm ci`, typecheck, default and staff builds and the image build
passed. The production container was tested against the Reporting backend built from
`origin/phase-3-spring-microservices` (`eff22b8`) with synthetic data and test-only grants: both reports, all five
histories with a culture version, pagination, print preparation, empty month, FORBIDDEN sections, 403 after a
permission was revoked, stopped Laboratory and Scheduling (UNAVAILABLE), stopped Audit (503, nothing shown),
a phone-width layout, and PDFs printed by headless Edge. Not tested: other browsers' print output, a printer,
401 expiry on these screens, more than two pages.

## Clinical workflows (branch `feature/frontend-clinical-workflows`)

| Area | Where | APIs | Permissions |
|---|---|---|---|
| Status and history | Clinical record (`#/clinical`) | `GET/PATCH /api/patients/{id}/status`, `GET .../status-history` | `patient.lifecycle.read`, `.write` |
| Allergies | same | `GET/POST .../allergies`, `GET/PATCH .../allergy-status` | `patient.clinical.read`, `.write` |
| Conditions, surgery, emergency contact | same | `.../medical-conditions[/{id}]`, `.../surgery-history`, `.../emergency-contact` | `patient.clinical.read`, `.write` |
| Vascular access | same | `GET/POST /api/vascular-accesses`, `PUT .../{id}/end`, `PUT .../{id}/primary` | `treatment.access.read`, `.approve` (register), `.manage` |
| Complications, interventions | Open treatment sheet under Patients | `GET/POST /api/treatment-sheets/{id}/complications`, `.../interventions` | `treatment.session-events.read`, `.record` |
| Appointment link | Draft sheet | `PUT /api/treatment-sheets/{id}` with `scheduleOccurrenceId`, `GET /api/schedule-occurrences` | `treatment.write`, `scheduling.read` |
| Attendance delivery | Linked sheet | `GET /api/treatment-sheets/{id}/attendance-delivery` | `treatment.read` |
| Sign-in sessions | Staff name in the header (`#/account`) | `GET /api/identity/sessions`, `POST .../{id}/revoke` | any signed-in account |

**Rules the screens follow**
- UNKNOWN, NO_KNOWN_ALLERGIES and KNOWN_ALLERGIES are worded differently; UNKNOWN never reads as none.
- No reactivation or death reversal is offered. Status, access end and primary changes, allergy declarations,
  appointment linking and session revocation ask for confirmation.
- The frontend never marks an appointment Attended; treatment start does, and the delivery state
  (PENDING, DELIVERED, CONFLICT, FAILED) is shown as returned. Delivery is polled for a minute, then on request.
- Events accept no entry on a draft or signed sheet. Recording one refreshes the sheet's revision without
  discarding unsaved measurement input.

**Not available from the backend:** editing or removing allergies, surgeries, events or accesses; correcting an
access end date; late entries after signing; changing or removing an appointment link; retrying a FAILED
delivery; clearing recorded allergies; a staff directory (other staff show as a short ID).

**Vascular access on a sheet:** selected on a draft (not in the "New treatment sheet" button itself). Only the
patient's current accesses established on or before today are offered. The service refuses another patient's or
an ended access (422). A selection can be replaced but not removed, because the API treats a missing value as
"keep". The sheet shows the snapshot stored at start, even after the access ends.

**Remaining UI limitations:** lists load 100 rows at a time; event times are entered to the minute.

**Verification (Docker Desktop, 2026-12-23)**
- `npm ci`, typecheck, default build, staff build and the production image build.
- Against the real backend at `eff22b8`, in an isolated Compose project with its own volumes (not the shared
  `localhost:3000` deployment), with synthetic records and test-only permission rows and workload certificate
  registration in that project's Identity database:
  - Browser: every write above; the three allergy states; an inactive patient; physician read-only view;
    register, primary conflict, replace and end access; events and signing; link, start, delivery PENDING then
    DELIVERED after retries; a cancelled linked appointment refusing to start; session revocation, including the
    browser's own session revoked elsewhere; one service stopped; phone width.
  - API through Nginx: foreign-patient appointment (422), appointment on a second draft (409), Monday stays MISSED
    after Wednesday is attended and after an explicit reschedule, events on a signed sheet (409), another sheet's
    complication (422), repeated idempotency key, three concurrent primary changes leaving one, physician and
    administrator denial, revoked session refused (401).
- Not tested: CONFLICT and FAILED delivery states (the screen text is untested), duplicate delivery at the
  workload protocol level, a second browser. No mocked responses were used.
- Which of these screens an account sees depends on its grants; see "Shared deployment" below.

## Backend gaps (no backend code changed)

| Gap | Effect in the UI |
|---|---|
| No read API for prescription acknowledgments | A nurse's earlier acknowledgment is not shown after reload; acknowledging again returns the same record. |
| No staff directory | Other staff appear as a shortened UUID. |
| No room-and-date occupancy or appointment listing | "Capacity overview" shows machine counts and capacity changes, not bookings per room. |
| No discovery of which overlays are enabled | A section can be visible while its service is absent; requests then fail with an error. |
| Demo accounts hold no reporting permission by default | Reporting is hidden until `--demo-reporting` is used. |
| A selected vascular access cannot be cleared | A draft keeps some access once one is chosen. |

## Not covered by the UI

Audit queries, staff administration, prescription deviations and amendments have no screen. Allergy and surgery
correction, access end-date correction, late event entries, changing an appointment link, retrying a failed
attendance delivery and patient-specific access control (ABAC) do not exist in the backend.

## Final verification (Docker Desktop, 2026-12-23)

**Builds:** `npm ci`, typecheck, default build, staff build, production image build and
`scripts/public_release_check.py`.

**Isolated backend** (project `dialycore-fe`, own volumes, integration backend sources as of `a9a2e51`, synthetic
records, test-only grants), driven through the production image in headless Edge:

| Workflow | Result |
|---|---|
| A registration, search, allergy, condition | Passed |
| B recurring schedule and revision, appointment, explicit reschedule keeps the original | Passed |
| C prescription, acknowledgment, access selection and change, appointment link, start, attendance delivered, events, sign and lock, snapshot after the access ended | Passed; the first link attempt returned 503 and a later run linked |
| D catalog submission, activation, order, discontinuation, course history | Passed |
| E numeric, UNKNOWN then NEGATIVE correction, culture and susceptibility versions | Passed |
| F patient report, histories, monthly statistics, print preparation, browser PDF | Passed on retry; the first request after start-up returned 503 (audit not acknowledged) |
| G list sessions, revoke others, revoked browser returns to sign-in, self sign-out | Passed |
| Administrator denial; physician has no access selector; 375 px width on all sections | Passed |
| Another patient's access (on create and save) and an ended access | Refused with 422 |

**Shared deployment** (`dialycore`, read-only): this build ran in a temporary container on its network; the three
demo accounts signed in, opened their menus for the synthetic patient `DEMO-HOSP-942100` without errors and signed
out. No clinical records were written. The frontend served on `localhost:3000` is still the older image.
Grants observed: the nurse has treatment, session-event, access read/use, scheduling, laboratory and catalog
submission; the physician has lifecycle and clinical write, access approve/manage, prescribing and corrections;
neither has reporting.

**Not tested at that point:** CONFLICT and FAILED delivery states, browsers other than Edge and the built-in browser, paper
printing, the legacy FastAPI mode in a browser.

## Release readiness (2026-12-23, after acceptance at `40956ff`)

### Dependencies

`npm audit --omit=dev` found nothing before or after: no shipped package is affected. All four findings were in
build tools, fixed within their major versions, and `npm audit` is now clean.

| Package | Before | After | Severity | Where it matters |
|---|---|---|---|---|
| `vite` | 6.4.3 | 6.4.6 | critical | Development server, mainly on Windows or when exposed to a network |
| `source-map-js` | 1.2.1 | 1.3.0 | high | Build |
| `postcss-selector-parser` | 6.1.4 | 6.1.6 | moderate | Build |
| `semver` | 6.3.1 | 6.3.2 | moderate | Build |

- `main` still has the old lockfile, and GitHub reports alerts against it until this change reaches `main`. The
  alert list needs a signed-in account and was not read; the findings above come from auditing `main`'s lockfile.
- Dependabot `dialycore#3` (Vite 6.4.6) is covered here.
- Dependabot `dialycore#1` moves Tailwind 3 to 4, a major upgrade that changes its configuration. Do not merge it.
- The legacy development server (`npm run dev` without `--mode staff`) listens on all interfaces.
- Not scanned: the container base images, and the Python and Java dependencies.

### Security review of the staff frontend

Fixed: search text (names, hospital numbers) in Nginx access and error logs; no Content-Security-Policy; the
legacy app and its `localStorage` token lookup in the staff build; a failed revocation leaving the workspace
signed in; the chart library keeping a measured patient value in the page after sign-out.

Unchanged and fine: tokens are in memory only; nothing clinical is stored in the browser or logged to the console;
API requests use `cache: no-store`; text is rendered escaped; the image runs as non-root.

Accepted limits:
- No idle timeout. A session lasts until sign-out, expiry or revocation.
- Menus follow the permissions held at sign-in. Services still refuse what was revoked later.
- No TLS in the image: keep it on loopback or terminate TLS in front.
- Server error details are shown as sent.
- The Gateway's and services' own logs are outside the frontend and were not reviewed.

### Browser check

`scripts/staff-browser-check.mjs` now asks whether the Orders service is deployed. If it is, the physician issues
and the nurse acknowledges a prescription through the API, and the script asserts that starting without selecting
it is refused. The backend rule is unchanged. `STAFF_BROWSER_URL` runs it against an already served build.
It was run with Playwright 1.57.0 and Chrome against a **stand-in API** in both modes; CI runs it against the real
staff stack when the pull request is opened. It creates records, so do not point it at a deployment you keep.

### Tests of this build

| Against | What | Result |
|---|---|---|
| Shared deployment, read-only, production image in a temporary container | Three widths on seven screens; no CSP violation; log check | Passed |
| Same, with mocked report data and error replies | Report and print layout with charts; 403, 409, 422, 500, 502, 503, 504 and offline messages; failed sign-out; expired session | Passed |
| Browser only | Required fields block registration without sending a request | Passed |

Workflows A to G were not repeated after these changes; they were last run at `40956ff`.

## Remaining dependencies

1. Open the pull request into `feature/full-compose-integration`; after CI and merge, rebuild only the frontend.
2. Merge or run Codex's RBAC provisioning, and decide whether the demo includes reporting.
3. Bring the patched lockfile to `main` to clear the GitHub alerts.
4. Backend items listed under "Not covered by the UI".
