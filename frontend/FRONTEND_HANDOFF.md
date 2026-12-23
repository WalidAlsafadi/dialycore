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

Typecheck is weak: the project has no `@types/react`, so most JSX props are unchecked.

## Backend gaps (no backend code changed)

| Gap | Effect in the UI |
|---|---|
| No read API for prescription acknowledgments | A nurse's earlier acknowledgment is not shown after reload; acknowledging again returns the same record. |
| No staff directory | Other staff appear as a shortened UUID. |
| No room-and-date occupancy or appointment listing | "Capacity overview" shows machine counts and capacity changes, not bookings per room. |
| No discovery of which overlays are enabled | A section can be visible while its service is absent; requests then fail with an error. |
| Demo seeds grant no catalog, scheduling or laboratory permission | Those screens are hidden or read-only for seeded accounts. |

## Not covered by the UI

Linking a treatment sheet to an appointment (needs the workload TLS overlay), attendance delivery status, patient lifecycle and clinical history, vascular access, session events, audit and reporting. Lists show up to 100 entries (appointments can load more).
