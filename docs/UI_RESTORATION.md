# Restoring the original interface

The Spring Boot staff application now uses the design of the original DialyCore React application (commit
`ccc0761`, still live as the public demo). Services, contracts and permissions did not change.

## Why a different interface appeared

The staff mode was written as a separate, minimal shell (`pages/StaffWorkflow.tsx`) next to the untouched
FastAPI application, so that the fallback stayed working. The original pages call the FastAPI API directly
(numeric patient IDs, email sign-in, one combined patient document), so they were not reused, and their design
was not carried over either.

## Before the change

| Area | Original | Staff application before |
|---|---|---|
| Sign-in | Two-column branded page | Plain centred form |
| Navigation | Top bar with icons, avatar menu, mobile menu | Two-row bar with a sign-out button |
| Dashboard | Greeting, four figures, two charts, queue | None |
| Patients | Page heading, live search, table, dialog | Search box, list of names, permanent form |
| Patient file | Summary card and five tabs | Separate workspaces |

## Screens

| Screen | Original | Restored |
|---|---|---|
| Sign-in | ![](images/ui-restoration/original-login.jpg) | ![](images/ui-restoration/restored-login.png) |
| Dashboard | ![](images/ui-restoration/original-dashboard.jpg) | ![](images/ui-restoration/restored-dashboard.png) |
| Patients | ![](images/ui-restoration/original-patients.jpg) | ![](images/ui-restoration/restored-patients.png) |
| Patient file | ![](images/ui-restoration/original-patient-file.jpg) | ![](images/ui-restoration/restored-patient-file.png) |

Also captured: [schedule](images/ui-restoration/restored-schedule.png),
[laboratory](images/ui-restoration/restored-laboratory.png),
[Unit Stats](images/ui-restoration/restored-unit-stats.png),
[patient file on a phone](images/ui-restoration/restored-mobile-patient-file.png). All records shown are synthetic.

## Reused and adapted

Reused unchanged: `BrandPanel` and `BrandLogo`, `Login.css`, the `components/ui` set (card, table, button,
dialog, tabs, badge, spinner, input, select) and the theme in `index.css`.

Adapted: the header from `App.tsx` (`components/layout/AppHeader.tsx`); the sign-in, dashboard, patient table and
patient file (`pages/staff/StaffLogin.tsx`, `Dashboard.tsx`, `PatientList.tsx`, `PatientDetails.tsx`). The
treatment sheet moved, unchanged in behaviour, to `TreatmentRecord.tsx`. The other workflow screens keep their
logic and gained the original page headings and card style.

The original FastAPI pages are still excluded from the staff build, and the bundle contains no `localStorage`
token code.

## Differences that remain, and why

| Difference | Reason |
|---|---|
| Username instead of email | Identity accounts have usernames only |
| No "Explore the Demo" | Identity has no read-only guest account |
| Dashboard figures are this month's appointments, treatments and complications, not today's, all-time or average duration | These are what Reporting can calculate. Without `reporting.unit.read` they read "Unavailable", never zero |
| Charts show appointment status and treatment state, not duration mix and anticoagulation | No service aggregates those settings |
| "Patient Files" replaces "Today's Schedule" | Scheduling lists appointments per patient only, not per day |
| Schedule is per patient, without the weekly room and period board | Same reason |
| Unit Stats has no blood-pressure or weight trends | No unit-wide measurement API |
| No status column in the patient table | Status is a separate, audited read per patient; it shows on the patient file |
| Extra navigation items and patient-file tabs | Prescriptions, medications, laboratory, clinical record, audit and staff are newer workflows |
| Forms inside the workflow tabs are simpler than the original order sheet | Each service saves its own versioned record; there is no single "save all" |

## Verification (2026-12-25, Docker Desktop)

On an isolated synthetic stack, the production Nginx image serving this build: typecheck; staff and default
builds; `scripts/staff-browser-check.mjs` (register, issue a prescription, record, sign, sign out); every screen
as nurse, physician, administrator and at 375 px with no console errors, failed requests or page overflow. The
dashboard figures for December 2026 (35 patients, 40 booked and 34 attended appointments, 34 started and 30
completed treatments, 2 complications) matched direct SQL counts. The frontend image itself was not rebuilt
locally (Docker Desktop's registry proxy refused connections); CI builds it.
