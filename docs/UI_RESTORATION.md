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

Original (left) and restored (right), both at 1440 by 900. All records shown are synthetic.

![Original and restored login, dashboard, patients and patient file](images/ui-restoration/comparison.png)

Also captured: [the "More" menu](images/ui-restoration/restored-more-menu.png),
[dialysis record](images/ui-restoration/restored-dialysis-record.png),
[schedule](images/ui-restoration/restored-schedule.png), [laboratory](images/ui-restoration/restored-laboratory.png),
[Unit Stats](images/ui-restoration/restored-unit-stats.png) and
[a patient file on a phone](images/ui-restoration/restored-mobile-patient-file.png).

## Reused and adapted

Reused unchanged: `BrandPanel` and `BrandLogo`, `Login.css`, the `components/ui` set (card, table, button,
dialog, tabs, badge, spinner, input, select) and the theme in `index.css`.

Adapted: the header from `App.tsx` (`components/layout/AppHeader.tsx`); the sign-in, dashboard, patient table and
patient file (`pages/staff/StaffLogin.tsx`, `Dashboard.tsx`, `PatientList.tsx`, `PatientDetails.tsx`). The
treatment sheet moved, unchanged in behaviour, to `TreatmentRecord.tsx`. The other workflow screens keep their
logic and gained the original page headings and card style.

The original FastAPI pages are still excluded from the staff build, and the bundle contains no `localStorage`
token code.

## Visual differences

Differences of appearance only; each could be changed without backend work.

| Where | Difference | Why it is this way |
|---|---|---|
| Top bar | A "More" menu after Unit Stats | Holds the newer pages, so the original four stay as they were |
| Login | The card sits lower, being shorter | It has no demo entry |
| Patient file | Seven tabs instead of five; Clinical Record also for physicians | Clinical record, schedule and report are newer workflows |
| Workflow tabs and pages | Cards, headings and tables use the original classes, but their forms are laid out more simply than the original order sheet, and several record lists are rows, not tables | Each service saves its own versioned record |

## Functional differences

These follow from what the services provide. Closing one needs backend work, which this change does not do.

| Difference | Reason |
|---|---|
| Username instead of email | Identity accounts have usernames only |
| No "Explore the Demo" | Identity has no read-only guest account |
| Dashboard shows this month's booked appointments, treatments and complications instead of sessions today, all-time sessions and average duration | These are what Reporting can calculate. Without `reporting.unit.read` they read "Unavailable", never zero |
| Charts show appointment status and treatment state instead of duration mix and anticoagulation | No service aggregates those settings |
| "Patient Files" replaces "Today's Schedule" | Scheduling lists appointments per patient, not per day |
| Schedule is per patient, without the weekly room and period board | Same reason |
| Unit Stats has no blood-pressure or weight trends | No unit-wide measurement API |
| No status column in the patient table | Status is a separate, audited read per patient; it shows on the patient file |
| No dry weight in the patient header | Choosing which prescription version supplies it would be a new clinical rule |
| Patient list loads 25 at a time and searches on the server, not by government ID | Patient Service search and paging |

No dashboard figure is written into the code; each comes from a service response.

## Verification (2026-12-25, Docker Desktop)

On an isolated synthetic stack, the production Nginx image serving this build: typecheck; staff and default
builds; `scripts/staff-browser-check.mjs` (register, issue a prescription, record, sign, sign out); every screen
as nurse, physician, administrator and at 375 px with no console errors, failed requests or page overflow. The
dashboard figures for December 2026 (37 patients at the time of the last run, 40 booked and 34 attended appointments, 34 started and 30
completed treatments, 2 complications) matched direct SQL counts. The frontend image itself was not rebuilt
locally (Docker Desktop's registry proxy refused connections); CI builds it.

## Follow-up in the review build

The review build restores the patient table's status column and the per-day room and period view, adds Overview and
Vascular Access tabs, and lays out the Doctor's Order like the original sheet. This supersedes the matching rows in
the difference tables above. Current screenshots and remaining differences: [REVIEW_BUILD.md](REVIEW_BUILD.md).
