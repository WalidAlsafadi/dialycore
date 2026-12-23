# Frontend handoff (branch `feature/frontend-spring`)

Scope: React staff mode (`vite --mode staff`) against Spring Cloud Gateway on `127.0.0.1:8088`.
The default mode (`App.tsx`, FastAPI) is unchanged and FastAPI is still required for it.

## Assessment (Milestone A)

| Area | State |
|---|---|
| `App.tsx`, `pages/` (dashboard, patients, sessions, schedule, stats) | FastAPI through `services/api.ts`, numeric IDs and legacy shapes. Not portable to Spring by changing URLs. |
| `components/ui`, `components/auth/BrandPanel` | Reused by staff mode. |
| `services/staffApi.ts` | Spring staff client: memory-only tokens, refresh rotation. |
| `pages/StaffWorkflow.tsx` | Previously one screen (patients and treatment sheets). |

## Foundation

- `StaffWorkflow.tsx` is the signed-in shell: one session, permission-aware navigation (`#/<section>`), one selected patient shared by sections.
- `pages/staff/` holds one file per workspace; `shared.tsx` holds form helpers.
- `staffApi.ts`: `create()` sends an `Idempotency-Key` and reuses it while an outcome is unknown; a failed refresh returns to sign-in; 400/401/403/404/409/422/503/504 have readable messages, and server problem details are shown when present.
- Permissions only hide controls. Services authorize every request. The client grants nothing.

## Verification

| Check | Environment | Result |
|---|---|---|
| `npm run typecheck`, default and `--mode staff` builds | Windows | Passed |
| Nurse sign-in, register, search, new sheet, save draft, 422 on start without prescription, sign-out | Built-in browser, native Spring jars and PostgreSQL on Windows (not Compose), Orders required | Passed |
| `scripts/staff-browser-check.mjs`, FastAPI mode in a browser | | Not run |

Later live checks use the repository Compose files.

## Backend dependencies and gaps

- With Orders enabled, starting a sheet requires an issued, personally acknowledged prescription version (the UI for this is Milestone B).
