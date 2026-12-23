# DialyCore demonstration walkthrough (about 20 minutes)

An academic demonstration with synthetic data only. It is not a clinical system, and the values below are not
recommendations. Steps follow the screens as built; the timings are estimates.

## Before the audience arrives

1. Put this frontend into the deployment (the running `localhost:3000` image may be older):

   ```sh
   docker build -t dialycore-frontend:latest ./frontend
   python microservices/scripts/full_stack.py start --no-build --demo-permissions --demo-reporting
   ```

   `--demo-reporting` gives the demo nurse the reporting permissions. Without it, skip part 7.
   See `microservices/FULL_STACK.md` for first-time setup.
2. Get the `demo-nurse` and `demo-physician` passwords from the private `stack.env`. Do not show the file.
3. Open two browser windows: **N** signed in as the nurse, **P** as the physician. Each has its own session.
4. Check the grants. The clinical record, vascular access and treatment event permissions are **not** part of
   either script option. The existing `dialycore` project had them when checked on 2026-12-23; a fresh one will
   not, and those buttons will be missing. Skip those steps or have the backend owner grant them.
5. Warm up: open one report. The first audited request after start-up can return 503; try again.
6. Pick a new hospital number such as `DEMO-HOSP-950001` (government ID `DEMO-GOV-00950001`), outside the seeded
   cohort. These records stay in the deployment, so use a new number for each rehearsal.

Backup: the seeded patient `DEMO-HOSP-942100` already has history, if any live step fails.

## 1. Introduction (1 min)

Say what runs: React through Spring Cloud Gateway to separate services, each with its own database.

## 2. Patient registration and record (3 min)

- **N, Patients:** register the patient, then search for the number and open them.
- **P, Clinical record:** find the same patient. Point out "Allergy status unknown", which is not "no allergies".
  Record an allergy and a medical condition.
- **P, Vascular access:** register an access (for example "Synthetic fistula", forearm, left) as primary.

## 3. Scheduling (3 min)

- **N, Scheduling:** create a recurring schedule (today as start, period code `PROF-AM`, a weekday, a room).
- Book a one-off appointment for today with the same code.
- Book a second one next week, open it and reschedule it. Show that the original stays, marked Rescheduled.

A period code of your own avoids "Room capacity is exhausted", which is also a fair thing to show.

## 4. Prescription (2 min)

- **P, Prescriptions:** new prescription (dry weight, sessions per week), save the draft, issue it.
- **N, Prescriptions:** open version 1 and acknowledge it. The acknowledgment is personal.

## 5. Treatment session (5 min)

- **N, Patients:** "New treatment sheet".
- Select the vascular access, then link today's appointment (confirm).
- Choose the issued prescription version, set status In progress, enter the start time and pre-treatment weight
  and blood pressure, leave the target weight empty, save. Show the frozen prescription and access, and the
  attendance delivery reaching "Delivered" ("Check again").
- Record a complication and an intervention for it.
- Set Completed, enter end time and post-treatment values, save, then "Sign & lock". The sheet is now read-only.

## 6. Medications and laboratory (3 min)

- **N, Medications:** submit a medication and a variant. **P:** search including inactive entries, activate both,
  create an order. Optionally discontinue it and show the course history. An order is not an administration.
- **N, Laboratory:** register viral serology and record `UNKNOWN`. **P:** correct it to `NEGATIVE` with a reason.
  Show that both versions remain and look different.
- If time allows: an investigation with a numeric result, or a culture with susceptibility.

## 7. Reporting (2 min)

- **N, Reporting:** show the patient report, open the complications history.
- "Prepare print", then "Print / Save as PDF". Say that histories are on screen only, not in the PDF.
- Monthly unit statistics for the current month. Counts only; no clinical rates are calculated.

## 8. Security (1 min)

- **N:** click the staff name, review sessions. Sign in as the nurse in a third window, revoke that session, and
  show that its next action returns to sign-in.
- Optionally sign in as `demo-admin`: no clinical workspace.

## Say honestly if asked

No audit viewer, no staff administration screen, no patient-specific access control, no medication administration
records, no correction of allergies or signed sheets, and no server-side PDF.
