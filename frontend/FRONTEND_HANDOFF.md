# Frontend handoff (branch `feature/frontend-spring`)

Scope: React staff mode (`vite --mode staff`) against Spring Cloud Gateway on `127.0.0.1:8088`.
The default mode (`App.tsx`, FastAPI) is unchanged and FastAPI is still required for it.

## Assessment (Milestone A)

| Area | State |
|---|---|
| `App.tsx`, `pages/` (dashboard, patients, sessions, schedule, stats) | FastAPI through `services/api.ts`, numeric IDs and legacy shapes. Not portable to Spring by changing URLs. |
| `components/ui`, `components/auth/BrandPanel` | Reused by staff mode. |
| `services/staffApi.ts` | Spring staff client: memory-only tokens, refresh rotation. |
| `pages/StaffWorkflow.tsx` | Was one screen (patients and treatment sheets); now the shell. |

## Implemented

- **Shell:** one session, permission-aware navigation (`#/<section>`), one selected patient shared by sections.
- **Client:** `staffApi.create()` sends an `Idempotency-Key` and reuses it while an outcome is unknown; a failed refresh returns to sign-in; 400/401/403/404/409/422/503/504 have readable messages, and server problem details are shown when present.
- **Patients and treatment:** existing workflow; a draft can be started with an issued prescription version, and the recorded snapshot is shown.
- **Prescriptions:** history, draft, new version, issue, discontinue (physician); personal acknowledgment (nurse).
- **Medications:** catalog search, submission, activation; variants; patient orders, discontinuation, substitution.
- **Scheduling:** rooms, capacity changes, recurring versions and slots, dated and one-off appointments, outcomes, explicit rescheduling, exception history.
- **Laboratory:** investigations, viral serology, cultures with per-version susceptibility; corrections add versions. UNKNOWN and NEGATIVE are styled differently.

Permissions only hide controls. Services authorize every request. The client grants nothing.

## Verification

| Check | Result |
|---|---|
| `npm run typecheck`, default and staff builds (Windows) | Passed |
| Milestone A: nurse sign-in, register, search, new sheet, save draft, 422 on start without prescription, sign-out. Native jars and PostgreSQL | Passed |
| Milestones B, C, D in the built-in browser against Docker Compose (Docker Desktop, 2026-12-23) | Passed, details below |
| `scripts/staff-browser-check.mjs`, FastAPI mode in a browser | Not run |

The Compose run used project `dialycore-fe` with the `staff`, `orders`, `scheduling` and `laboratory` overlays,
built from this branch. Ports were moved to 18088, 18761, 18888 and 3001 with temporary override files, because
`dialycore-phase3` was running on the usual ones. Records were synthetic. Catalog, scheduling and laboratory
permissions were fixture grants in that project's disposable Identity database.

- **B:** prescription draft, issue, new version supersedes, discontinue; acknowledgment; a mismatched target weight
  is rejected; linked start takes the prescribed weight and records the snapshot; complete, sign and lock.
  Medication and variant submission, activation, two orders, substitution, discontinuation.
- **C:** room, weekly Monday and Wednesday schedule, dated occurrences, Monday Missed stays Missed after Wednesday
  Attended, explicit replacement, full room returns 409, capacity change then booking, cancellation with reason,
  schedule replacement creating version 2.
- **D:** investigation, serology and culture record and correction; UNKNOWN and NEGATIVE styled differently;
  replaced versions retained; each culture version keeps its own susceptibility; a stopped Laboratory service
  shows the 503 message without signing out.

Found and fixed: the culture correction form prefilled the previous report time. It now requires a new one, as the
other correction forms do.

Not exercised: session expiry (401), a 403 from a service, idempotent retry after a lost response, catalog
deactivation, linking a sheet to an appointment.

`@types/react` and `@types/react-dom` are now development dependencies, so JSX and component props are checked.
`strict` is not enabled in `tsconfig.json` (it never was). `tsc --noEmit --strict` reports 17 errors, all in the
legacy `pages/PatientDetails.tsx`.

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

There is no `reporting.read` permission. None of these is seeded for demo accounts.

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

**Remaining UI limitations:** a sheet cannot yet select a vascular access for the treatment
(`vascularAccessId`, `treatment.access.use`); lists load 100 rows at a time; event times are entered to the minute.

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
- The shared deployment assigns none of the lifecycle, clinical, access or session-event permissions, so those
  screens stay hidden or refused there until they are granted.

## Backend gaps (no backend code changed)

| Gap | Effect in the UI |
|---|---|
| No read API for prescription acknowledgments | A nurse's earlier acknowledgment is not shown after reload; acknowledging again returns the same record. |
| No staff directory | Other staff appear as a shortened UUID. |
| No room-and-date occupancy or appointment listing | "Capacity overview" shows machine counts and capacity changes, not bookings per room. |
| No discovery of which overlays are enabled | A section can be visible while its service is absent; requests then fail with an error. |
| Demo seeds grant no catalog, scheduling or laboratory permission | Those screens are hidden or read-only for seeded accounts. |

## Not covered by the UI

Audit queries, prescription deviations and amendments have no screen. See the limitations in the sections above.
