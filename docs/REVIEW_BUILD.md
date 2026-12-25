# Review build: final interface, essential features and synthetic unit data

Branch `feature/review-build`, started from `feature/restore-original-ui` at `9512487`. **Approved by the owner on 25 December 2026.** At the time of review nothing was
merged into `chore/final-public-release`, `phase-3-spring-microservices` or `main` until the owner has reviewed the
running application and approved it. All records described here are synthetic.

## Open the review copy

It runs beside the everyday stack, with its own Compose project (`dialycore-review`), port, volumes and
configuration directory (`%USERPROFILE%\DialyCoreReview`).

- Address: <http://127.0.0.1:3100>
- Sign-in passwords: `review-accounts.env` in the configuration directory. They are not in Git.

| Username | Person | Role |
|---|---|---|
| `samir.haddad` | Dr. Samir Haddad, Consultant Nephrologist | Physician |
| `lina.khoury` | Dr. Lina Khoury, Nephrology Specialist | Physician |
| `rana.mansour` | Rana Mansour, Head Nurse | Nurse |
| `omar.saleh`, `dana.najjar` | Dialysis Nurses | Nurse |
| `hiba.darwish` | Scheduling Nurse | Nurse |
| `yousef.barghouti` | Laboratory Liaison Nurse | Nurse |
| `nadia.qasem` | Systems Administrator | System administrator |

Stop and start it again without removing anything:

```powershell
$env:DIALYCORE_PROJECT="dialycore-review"; $env:DIALYCORE_FRONTEND_PORT="3100"; python microservices/scripts/full_stack.py --config-dir "$HOME\DialyCoreReview" compose stop
```

```powershell
$env:DIALYCORE_PROJECT="dialycore-review"; $env:DIALYCORE_FRONTEND_PORT="3100"; python microservices/scripts/full_stack.py --config-dir "$HOME\DialyCoreReview" compose start
```

To build it from nothing elsewhere, use a new project name and configuration directory, run
`full_stack.py ... start --initialize --demo-permissions --demo-reporting`, then:

```powershell
python backend/generate_demo_data.py --output "$HOME\dialycore-source\dialycore_demo.db"
```

```powershell
python microservices/scripts/realistic_data.py --apply --local-demo --config-dir "$HOME\DialyCoreReview" --source "$HOME\dialycore-source\dialycore_demo.db"
```

The first command needs the backend's Python requirements. The loader writes only through the services, refuses
a deployment without the synthetic marker, journals each write and can be rerun. If Docker reports that all
address pools are used, create the missing Compose networks with explicit subnets; no existing network needs to
be removed.

## What the review build does

- **Original design everywhere.** The pages use the original header, tables, cards, dialogs and theme.
- **Patients:** the Status column is back, filled by one request for each page of patients.
- **Patient file:** an Overview tab, a separate Vascular Access tab, and tabs that wrap instead of scrolling.
- **Doctor's Order:** one sheet laid out like the original, showing diagnoses, blood group, serology,
  anticoagulation, dry weight, access, prescription and current medications. "Edit Sheet" edits only the
  prescription and saves a new draft. Issued versions, acknowledgments and history are kept. There is no
  "Save All" across services.
- **Schedule:** a day view by room and period, with a patient's recurring schedule in their file.
- **Staff accounts:** create, change roles and position, set permission overrides, activate or deactivate, reset
  a password with a one-time temporary password, and see security events. Everyone can change their own password.
- **Attribution:** staff names replace internal identifiers.
- **Identifiers:** file numbers look like `DC-500001` and government IDs like `ZZ-50000001`. They are not real.

## Navigation

| Account | Top bar | Under "More" | Avatar menu |
|---|---|---|---|
| Nurse, Physician | Dashboard, Patients, Schedule, Unit Stats | Prescriptions, Medications, Laboratory, Clinical Record | Account security, Sign out |
| System administrator | Audit, Staff | none | Account security, Sign out |

Patient file: Overview, Doctor's Order, Dialysis Record, Drugs, Lab Investigations, Cultures, Clinical Record,
Vascular Access, Schedule, Report. What appears follows the account's permissions; administrators get no
clinical pages.

## Screenshots

Original (left) and review build (right):

![Original and review build](images/review/comparison.png)

| Area | Screens |
|---|---|
| Sign-in | [sign-in](images/review/nurse-login.png), [forced password change](images/review/forced-password-change.png), [account security](images/review/nurse-account.png) |
| Dashboard and lists | [dashboard](images/review/nurse-dashboard.png), [patients](images/review/nurse-patients.png), [More menu](images/review/nurse-more-menu.png) |
| Patient file | [overview](images/review/physician-file-overview.png), [doctor's order](images/review/physician-file-doctors-order-full.png), [dialysis record](images/review/nurse-file-dialysis-record.png), [clinical record](images/review/nurse-file-clinical-record.png), [vascular access](images/review/nurse-file-vascular-access.png), [drugs](images/review/nurse-file-drugs.png), [laboratory](images/review/nurse-file-lab-investigations.png), [cultures](images/review/nurse-file-cultures.png), [schedule](images/review/nurse-file-schedule.png), [report](images/review/nurse-file-report.png) |
| Unit | [day schedule](images/review/nurse-scheduling.png), [unit statistics](images/review/nurse-reporting.png) |
| Administration | [staff](images/review/admin-staff.png), [add account](images/review/admin-staff-add.png), [manage account](images/review/admin-staff-manage.png), [audit](images/review/admin-audit.png) |
| Phone | [dashboard](images/review/mobile-dashboard.png), [patients](images/review/mobile-patients.png), [doctor's order](images/review/mobile-file-doctors-order.png), [medications](images/review/mobile-medications.png), [laboratory](images/review/mobile-laboratory.png), [prescriptions](images/review/mobile-prescriptions.png), [clinical record](images/review/mobile-clinical.png) |

## Backend added

| Endpoint | Purpose |
|---|---|
| `POST /api/identity/password` | Change one's own password and revoke other sessions |
| `GET /api/identity/roles`, `GET /api/identity/staff-names` | Role list and staff names |
| `POST /api/identity/staff`, `PUT /api/identity/staff/{id}/roles` | Create an account, change roles and position |
| `POST /api/identity/staff/{id}/password-reset` | Temporary password, sessions revoked, change required |
| `GET /api/identity/staff/{id}/security-events` | Account security events |
| `GET /api/patients/statuses` | Statuses for one page of patients, each read audited |
| `GET /api/schedule-day` | Read-only appointments of one day |
| `GET /api/prescriptions/{versionId}/acknowledgments` | Which nurses acknowledged a version |

Additive Flyway migrations: Identity `V17__account_management.sql`, Patient
`V4__synthetic_identifier_format.sql`. No applied migration was edited and no role gained a permission.

## Synthetic data loaded

| Module | Records |
|---|---|
| Patients | 60 patients, 180 conditions, 12 allergies (24 declarations), 35 surgeries, 60 contacts, 9 status changes |
| Vascular access | 66 accesses, 6 ended |
| Dialysis record | 462 sheets, 461 started, 460 finished, 458 signed, 15 complications, 15 interventions |
| Scheduling | 3 rooms, 51 recurring schedules, 791 appointments, 3 rescheduled, 1 capacity change |
| Orders | 119 prescription versions, 114 issued, 7 discontinued, 122 nurse acknowledgments |
| Medications | 6 medications, 12 variants, 203 orders, 9 discontinued, 8 substitutions |
| Laboratory | 1,440 investigations (1,447 result versions), 180 serology records, 12 cultures with 24 reports |
| Staff | 8 accounts from the loader, 3 bootstrap accounts, 1 deactivated account left by the account test |

The source is the original application's synthetic generator. A second loader run made no new writes. The
everyday stack and its databases were not touched.

## Verification (25 December 2026, Docker Desktop)

| Check | Result |
|---|---|
| `mvn verify` in a Maven 3.9.11 / Java 21 container | 78 tests, no failures |
| Python tooling tests | 28 tests, no failures |
| TypeScript check, staff build and public-demo build | passed |
| Docker image builds and full review stack health | passed |
| Data load, then replay | 60 patients; replay wrote nothing |
| Identifier migration on rows in the old `DEMO-` format (throwaway PostgreSQL) | converted in place, new format enforced |
| Account flow in Chrome: create, forced change, reset, session cut-off, deactivate | 7 of 7 passed |
| Screens for nurse, physician, administrator and phone width | no console errors, failed requests, alerts or overflow |
| `scripts/public_release_check.py`, and a search of the branch history for the review passwords | nothing found |
| The repository's staff browser check, on an older test stack upgraded to these images | passed |
| Upgrade of that stack with existing `DEMO-` records, then verification of its cohort | healthy, passed |
| Linux CI | **not run yet**: it starts when a pull request is opened for this branch |

## Limitations

- Times of recording, issuing, acknowledging and signing are the load time, because the services stamp them.
  Clinical dates (sessions, appointments, specimens) are historical.
- `demo-nurse`, `demo-physician` and `demo-admin` still exist with "Demo" names: the stack creates them and the
  automated checks use them. They can be deactivated on the Staff page after review, but the loader and demo
  tooling then refuse to write.
- The original sheet's "Date of HD (start)" and transfusion flag are not stored by the services. "Cause of HD"
  shows the recorded diagnoses. The patient header has no dry weight.
- Dashboard and Unit Stats show what Reporting can calculate: no duration or anticoagulation mix, and no
  unit-wide blood-pressure or weight trends.
- The day view loads patient names from the patient list and covers up to 1,000 patients.
- Central Audit covers treatment changes and reads and reports; other services keep local records.
- Only the three approved roles exist. No email recovery, MFA or SSO. No idle timeout, and no TLS in the
  containers.
- The everyday stack on port 3000 still runs the earlier build until a merge is approved and it is rebuilt.

## After approval

Merge order and release steps are unchanged from [the finalization checklist](SUBMISSION_FINALIZATION.md).
