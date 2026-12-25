# DialyCore demonstration walkthrough (about 20 minutes)

An academic demonstration with synthetic data only. It is not a clinical system, and the values below are not
recommendations. Steps follow the screens as built; the timings are estimates for a presenter, not measured. An automated browser run
of parts 2 to 8 passed on 2026-12-24 on an isolated stack, before the [original design was restored](../docs/UI_RESTORATION.md);
medication discontinuation was not included. The restored screens passed the shorter `staff-browser-check.mjs`.

## Preparation (do this well before the audience arrives)

### 1. Rebuild only the frontend image

The frontend running on `localhost:3000` is not updated by merging. From a checkout that contains the merged
frontend and backend, with the project already initialized (`microservices/FULL_STACK.md`):

```powershell
docker build -t dialycore-frontend:latest ./frontend
```

```powershell
python -B microservices/scripts/full_stack.py compose up -d --no-build --no-deps frontend
```

The second command recreates the frontend container only. To confirm it is the new build, this must print a
`Content-Security-Policy` line:

```powershell
curl.exe -sI http://127.0.0.1:3000/
```

### 2. Accounts and permissions

Accounts are `demo-nurse`, `demo-physician` and `demo-admin`. Passwords are in the private `stack.env`
(`DEMO_NURSE_PASSWORD`, `DEMO_PHYSICIAN_PASSWORD`, `DEMO_ADMIN_PASSWORD`). Never show that file.

| Demonstration step | Account | Needs |
|---|---|---|
| Register, schedule, treatment sheet, sign | nurse | role grants and `scheduling.*` |
| Record allergy and condition, register access | physician | `patient.clinical.*`, `treatment.access.approve`, `.manage` |
| Select access, record events | nurse | `treatment.access.use`, `treatment.session-events.record` |
| Issue prescription, order medication | physician | role grants and `orders.catalog.approve` |
| Laboratory create, then correct | nurse, then physician | `laboratory.*` |
| Reporting | nurse | `reporting.*`, **opt-in** |

- Scheduling, laboratory and catalog grants: `full_stack.py start --demo-permissions`.
- Clinical record, vascular access and event grants: `microservices/scripts/final_demo_rbac.py --apply
  --local-demo`. See [run order](../docs/DEMO_DATA_AND_RBAC.md#run-order).
- Reporting is **not** granted by default: `final_demo_rbac.py --apply --local-demo --reporting`, or
  `full_stack.py start --demo-reporting`. Without it, the Unit Stats menu is absent; skip part 7.
- `--reporting` grants **only** Reporting. It does not replace the run without the flag; if the Clinical record
  menu is missing, that run was skipped.

A button or menu that is missing means the grant is missing.

### 3. Service readiness

- Every container of project `dialycore` reports healthy (19 on 2026-12-23):

  ```powershell
  docker ps --filter label=com.docker.compose.project=dialycore --format "{{.Names}}: {{.Status}}"
  ```

- `http://127.0.0.1:3000/healthz` returns `ok` (this checks Nginx only).
- Sign in as the nurse and open each menu once. No red message should appear.
- Warm up: link one appointment and open one report. The first such request after start-up has returned 503
  before; repeating it worked.

### 4. Records for the live run

Use a new hospital number such as `DEMO-HOSP-950001` (government ID `DEMO-GOV-00950001`), outside the seeded
cohort. The records stay in the deployment, so take a new number for each rehearsal. Keep `DEMO-HOSP-942100`,
which already has history, as the fallback if a live step fails.

Open two browser windows: **N** signed in as the nurse, **P** as the physician.

## Script

### 1. Introduction (1 min)

React through Spring Cloud Gateway to separate services, each with its own database.

### 2. Patient registration and record (3 min)

- **N, Dashboard**, then **Patients:** "Add Patient", go back to the list, search for the number and choose "Details".
  The patient file has a tab for each workflow; **Clinical**, under **More**, is the same record. Prescriptions, Medications, Laboratory, Audit and Staff are under
  **More** too (an account with only one of them sees it in the bar).
- **P, Clinical:** note "Allergy status unknown". Record an allergy and a medical condition.
- **P, Vascular access** (same screen): register an access (for example "Synthetic fistula", forearm, left) as primary.

**Expect:** "Patient registered" on the new file; the allergy state changes to known allergies; the access is listed.

### 3. Scheduling (3 min)

- **N, Schedule:** create a recurring schedule (today as start, period code `PROF-AM`, a weekday, a room).
- Book a one-off appointment for today with the same code.
- Book a second one next week, open it and reschedule it.

**Expect:** "Version 1" of the schedule; the original appointment stays, marked Rescheduled, next to its
replacement. "Room capacity is exhausted" means that date and period are full: use your own period code.

### 4. Prescription (2 min)

- **P, Prescriptions:** new prescription (dry weight, sessions per week), save the draft, issue it.
- **N, Prescriptions:** open version 1 and acknowledge it.

**Expect:** "Version 1: Issued", then the nurse's own acknowledgment.

### 5. Treatment session (5 min)

- **N, Patients:** open the patient, "Dialysis Record", "New treatment sheet". Select the vascular access, then link today's appointment and confirm; the link is permanent.
- First save with status In progress **without** choosing a prescription version, to show the refusal.
- Choose the version, enter start time, pre-treatment weight and blood pressure, leave target weight empty, save.
- Record a complication and an intervention for it.
- Set Completed, enter end time and post-treatment values, save, then "Sign & lock".

**Expect:** "An issued prescription version is required"; then the frozen prescription and access; attendance
delivery "Delivered" (use "Check again"); "Signed and locked by Demo Nurse" with all inputs disabled.

### 6. Medications and laboratory (3 min)

- **N, Medications:** submit a medication and a variant. **P:** search including inactive entries, activate both,
  create an order, optionally discontinue it (it asks for confirmation).
- **N, More, Laboratory, Viral serology:** register and record `UNKNOWN`. **P:** correct it to `NEGATIVE` with a reason.

**Expect:** the course in the patient's history; both result versions, "UNKNOWN (not determined)" styled
differently from NEGATIVE, the first marked as replaced and retained.

### 7. Reporting, if granted (2 min)

- **N, Unit Stats:** this month's statistics open first. Choose "Patient report", then show the report and open the complications history.
- "Prepare print", then "Print / Save as PDF". 

**Expect:** unavailable or forbidden sections say so and are never shown as zero; histories are on screen only, not
in the PDF; monthly figures are counts.

### 8. Security (1 min)

- **N:** open the avatar menu, "Account security". Sign in as the nurse in a third window, revoke that session from the first, then
  open a different menu in the third window (the menu already open does not reload).
- Continue with part 9.

**Expect:** the revoked window returns to "Your session ended"; the administrator sees only the Staff menu.

### 9. Administration and audit (2 min)

- Sign in as `demo-admin`. **Staff:** open Demo Physician, choose `audit.read`, **Allow**, give a reason, save.
- **P:** sign out and in again, then open **Audit**. Search the action `SHEET_SIGNED`.
- **Admin:** set `audit.read` back to **Follow the role**.

**Expect:** the administrator has no clinical menu and cannot change their own account; the change is listed under
"Recent staff changes"; the physician sees the signed treatment and, after reloading, the search itself.

## Known limitations (say so if asked)

- No account creation or password reset; central audit does not cover every service; no patient-specific access
  control.
- No medication administration records, dialysis adequacy or server-side PDF.
- Allergies, surgeries, events and signed sheets cannot be corrected; a selected access can be replaced, not
  removed; an appointment link cannot be changed; a failed attendance delivery cannot be retried.
- No automatic sign-out on an idle screen. Sign out before leaving the computer.
