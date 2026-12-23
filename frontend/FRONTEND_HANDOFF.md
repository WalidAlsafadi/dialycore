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
| Milestone A: nurse sign-in, register, search, new sheet, save draft, 422 on start without prescription, sign-out. Built-in browser, native jars and PostgreSQL, not Compose | Passed |
| Prescriptions, acknowledgment, linked treatment start, medications (B) | **Not verified** |
| Scheduling (C) | **Not verified** |
| Laboratory (D) | **Not verified** |
| `scripts/staff-browser-check.mjs`, FastAPI mode in a browser | Not run |

The Compose run for B and C did not start: port 8888 was taken by the `dialycore-phase3` project from the main checkout, which was left running. No second stack was started beside it.

Typecheck is weak: the project has no `@types/react`, so most JSX props are unchecked.

### To verify

Add to `compose.yml` the overlays `staff`, `orders`, `scheduling`, `laboratory`, run `npm run dev -- --mode staff`, then check:

1. Physician drafts and issues; nurse acknowledges; nurse starts, completes and signs a linked sheet.
2. Scheduling: Monday Missed stays Missed after Wednesday Attended; explicit replacement; a full room returns 409.
3. Laboratory: initial UNKNOWN, correction to NEGATIVE, both versions shown; culture correction keeps each version's susceptibility.

The seeded demo roles have no catalog, scheduling or laboratory permissions. Testing those needs fixture grants in a disposable Identity database, as CI does.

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
