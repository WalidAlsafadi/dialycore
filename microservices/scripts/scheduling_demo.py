"""Verify Scheduling through Gateway and its independent disposable CI database."""

import json
import os
import subprocess
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from threading import Barrier
from time import monotonic, sleep
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4

from orders_demo import new_patient
from staff_demo import GATEWAY, ROOT, SHEETS, call, check, login


ROOMS = GATEWAY + "/api/schedule-rooms"
SCHEDULES = GATEWAY + "/api/recurring-schedules"
OCCURRENCES = GATEWAY + "/api/schedule-occurrences"
EXCEPTIONS = GATEWAY + "/api/schedule-exceptions"


def compose(*args, stdin_text=None):
    return subprocess.check_output([
        "docker", "compose", "-f", str(ROOT / "compose.yml"), "-f", str(ROOT / "compose.staff.yml"),
        "-f", str(ROOT / "compose.orders.yml"), "-f", str(ROOT / "compose.scheduling.yml"),
        "-p", os.getenv("ORDERS_COMPOSE_PROJECT", "dialycore-staff"), *args,
    ], text=True, input=stdin_text).strip()


def sql(service, db, statement):
    return compose("exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", db, "-d", db, "-Atc", statement)


def write(url, body, token, expected=201, *, key=None, method=None):
    return call(url, body=body, token=token, key=key or uuid4(), expected=expected, method=method)


def ready(admin):
    deadline = monotonic() + 90
    while True:
        try:
            call(ROOMS, token=admin, expected=403)
            return
        except (RuntimeError, URLError):
            if monotonic() >= deadline:
                raise
            sleep(2)


def grant_fixture_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT a.staff_id, p.permission_code, true FROM staff_accounts a CROSS JOIN permissions p
        WHERE (a.username = 'demo-nurse' AND p.permission_code IN
            ('scheduling.read', 'scheduling.book', 'scheduling.outcomes', 'scheduling.resources'))
           OR (a.username = 'demo-physician' AND p.permission_code = 'scheduling.lookup')
        ON CONFLICT DO NOTHING
        """)


def book(room, patient, date, period):
    return {"patientId": str(patient), "roomId": str(room), "appointmentDate": date.isoformat(), "period": period}


def schedule_slot(room, weekday, period):
    return {"roomId": str(room), "dayOfWeek": weekday, "period": period, "plannedDurationHours": 4}


def materialize(slot, date, token, expected=201):
    return write(OCCURRENCES, {"slotId": slot, "appointmentDate": date.isoformat()}, token, expected)


def outcome(occurrence, status, token, expected=200):
    return write(OCCURRENCES + f"/{occurrence}/status", {"status": status}, token, expected, method="PATCH")


def missed_and_replaced(nurse, patient, room, monday):
    initial = {"patientId": str(patient), "effectiveFrom": monday.isoformat(),
               "slots": [schedule_slot(room, 1, "AM"), schedule_slot(room, 3, "AM")]}
    create_key = uuid4()
    first = write(SCHEDULES, initial, nurse, key=create_key)
    check(write(SCHEDULES, initial, nurse, key=create_key) == first, "Recurring create retry changed the version")
    write(SCHEDULES, initial, nurse, 409)
    mon_slot, wed_slot = (entry["slotId"] for entry in first["slots"])
    monday_id = materialize(mon_slot, monday, nurse)["occurrenceId"]
    materialize(mon_slot, monday + timedelta(days=1), nurse, 422)
    wednesday_id = materialize(wed_slot, monday + timedelta(days=2), nurse)["occurrenceId"]
    outcome(monday_id, "MISSED", nurse)
    outcome(wednesday_id, "ATTENDED", nurse)
    history = call(OCCURRENCES + f"?patientId={patient}", token=nurse)
    check([(row["occurrenceId"], row["status"]) for row in history] ==
          [(monday_id, "MISSED"), (wednesday_id, "ATTENDED")], "Regular attendance altered the missed appointment")
    check(call(EXCEPTIONS + f"?occurrenceId={monday_id}", token=nurse) == [], "An automatic replacement was recorded")
    outcome(monday_id, "ATTENDED", nurse, 409)
    replacement = {"occurrenceId": monday_id, "roomId": str(room),
                   "appointmentDate": (monday + timedelta(days=8)).isoformat(), "period": "EXTRA",
                   "reason": "Explicit synthetic replacement"}
    key = uuid4()
    link = write(EXCEPTIONS, replacement, nurse, key=key)
    check(write(EXCEPTIONS, replacement, nurse, key=key) == link, "Rescheduling retry created a second replacement")
    write(EXCEPTIONS, replacement, nurse, 409)
    check(call(OCCURRENCES + "/" + link["replacementOccurrenceId"], token=nurse)["slotId"] is None,
          "Explicit replacement became part of the recurrence")
    check(call(OCCURRENCES + "/" + monday_id, token=nurse)["status"] == "MISSED", "Replacement erased missed history")
    return first, monday_id, wednesday_id, link


def verify_revision(nurse, first, patient, room, other_room, future_monday):
    old_id = first["schedule"]["scheduleId"]
    pending = materialize(first["slots"][0]["slotId"], future_monday, nurse)["occurrenceId"]
    create = {"patientId": str(patient), "replacesScheduleId": old_id, "effectiveFrom": future_monday.isoformat(),
              "slots": [schedule_slot(other_room, 1, "PM"), schedule_slot(room, 3, "AM")],
              "reason": "Synthetic recurrence revision"}
    overrides = ROOMS + f"/{other_room}/capacity-overrides"
    override = {"effectiveDate": future_monday.isoformat(), "period": "PM", "availableMachines": 0,
                "reason": "Synthetic room closure"}
    write(overrides, override, nurse)
    key = uuid4()
    write(SCHEDULES, create, nurse, 409, key=key)
    check(call(OCCURRENCES + f"/{pending}", token=nurse)["status"] == "SCHEDULED" and
          call(SCHEDULES + f"/{old_id}", token=nurse)["schedule"]["status"] == "OPEN",
          "Rejected version partially changed a booking or schedule")
    write(overrides, {**override, "availableMachines": 2, "reason": "Synthetic room reopened"}, nurse)
    revised = write(SCHEDULES, create, nurse, key=key)
    prior = call(SCHEDULES + f"/{old_id}", token=nurse)
    check(prior["schedule"]["effectiveUntil"] == future_monday.isoformat() and prior["slots"] == first["slots"],
          "Earlier recurring settings were rewritten")
    history = call(SCHEDULES + f"?patientId={patient}", token=nurse)
    check([row["version"] for row in history] == [2, 1], "Expected two recurring versions")
    change = call(EXCEPTIONS + f"?occurrenceId={pending}", token=nurse)
    replacement = call(OCCURRENCES + "/" + change[0]["replacementOccurrenceId"], token=nurse)
    check(len(change) == 1 and replacement["slotId"] == revised["slots"][0]["slotId"] and
          replacement["roomId"] == str(other_room) and replacement["period"] == "PM" and
          call(OCCURRENCES + f"/{pending}", token=nurse)["status"] == "RESCHEDULED",
          "The version did not update the future booking while preserving its original")


def concurrent_last_slot(nurse, patients, room, date):
    barrier = Barrier(len(patients))

    def attempt(patient):
        raw = json.dumps(book(room, patient, date, "LAST")).encode()
        request = Request(OCCURRENCES, raw, {"Content-Type": "application/json",
                          "Idempotency-Key": str(uuid4()), "Authorization": "Bearer " + nurse})
        barrier.wait(timeout=10)
        try:
            with urlopen(request, timeout=15) as response:
                return response.status
        except HTTPError as error:
            with error:
                return error.code

    with ThreadPoolExecutor(len(patients)) as executor:
        check(sorted(executor.map(attempt, patients)) == [201, 409], "Concurrent bookings overbooked the last machine")
    url = ROOMS + f"/{room}/capacity-overrides"
    override = write(url, {"effectiveDate": date.isoformat(), "period": "last", "availableMachines": 0,
                           "reason": "Synthetic machine unavailable"}, nurse)
    check(override["capacityConflict"] and call(url + f"?date={date}", token=nurse)[0]["capacityConflict"],
          "A lower capacity did not flag the existing booking conflict")
    write(OCCURRENCES, book(room, patients[0], date, "LAST"), nurse, 409)


def verify_internal(nurse, physician, occurrence, patient):
    internal = f"/internal/schedule-occurrences/{UUID(occurrence)}"
    call(GATEWAY + internal, token=physician, expected=404)
    call(OCCURRENCES + f"/{occurrence}", token=physician, expected=403)

    def direct(token):
        headers = f"Authorization: Bearer {token}\n" if token else ""
        output = compose("exec", "-T", "scheduling-service", "curl", "-sS", "-H", "@-",
                         "-w", "\nHTTP_STATUS=%{http_code}", "http://127.0.0.1:8085" + internal,
                         stdin_text=headers)
        body, marker, status = output.rpartition("HTTP_STATUS=")
        check(marker and status.isdecimal(), "Direct occurrence lookup did not provide an HTTP status")
        return body, status

    check(direct(None)[1] == "401" and direct(nurse)[1] == "403", "Internal authorization was bypassed")
    body, status = direct(physician)
    check(status == "200" and json.loads(body)["patientId"] == str(patient) and
          set(json.loads(body)) == {"occurrenceId", "patientId", "appointmentDate", "period", "status"},
          "Protected internal lookup did not return its minimal verified reference")


def verify_storage(room, monday_id, wednesday_id, exception, patient):
    scheduling = sql("scheduling-db", "dialycore_scheduling", f"""
        SELECT current_database(),
            (SELECT status FROM schedule_occurrence WHERE occurrence_id = '{UUID(monday_id)}'),
            (SELECT status FROM schedule_occurrence WHERE occurrence_id = '{UUID(wednesday_id)}'),
            (SELECT count(*) FROM schedule_occurrence WHERE room_id = '{room}' AND period = 'LAST' AND status = 'SCHEDULED'),
            (SELECT count(*) FROM schedule_exception WHERE exception_id = '{UUID(exception["exceptionId"])}'
                AND replacement_occurrence_id = '{UUID(exception["replacementOccurrenceId"])}'),
            (SELECT count(*) FROM outbox_event WHERE event_type = 'SCHEDULE_EXCEPTION_RECORDED'
                AND payload->>'entity_id' = '{UUID(exception["exceptionId"])}'),
            to_regclass('patients') IS NULL, to_regclass('prescription_version') IS NULL,
            NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = 'schedule_occurrence'
                AND column_name = 'treatment_session_id'),
            NOT EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_attribute a
                ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
                WHERE c.conrelid IN ('schedule_occurrence'::regclass, 'recurring_schedule'::regclass)
                    AND c.contype = 'f' AND a.attname = 'patient_id')
        """)
    check(scheduling == "dialycore_scheduling|MISSED|ATTENDED|1|1|1|t|t|t|t",
          "Scheduling ownership, capacity, outcome history or outbox SQL failed")
    treatment = sql("treatment-db", "dialycore_treatment", f"""
        SELECT count(*), to_regclass('schedule_occurrence') IS NULL FROM dialysis_sessions WHERE patient_id = '{patient}'
        """)
    check(treatment == "0|t", "Appointments created treatment rows or crossed the database boundary")


def verify_treatment_reference_guard(nurse, patient, occurrence):
    appointment_url = OCCURRENCES + f"/{occurrence}"
    before = call(appointment_url, token=nurse)
    body = {"patientId": str(patient)}
    write(SHEETS, {**body, "scheduleOccurrenceId": str(occurrence)}, nurse, 503)
    draft = write(SHEETS, body, nurse)
    draft_id = UUID(draft["sessionId"])
    check("scheduleOccurrenceId" not in draft and draft["state"] == "DRAFT",
          "Unlinked draft no longer preserves the staff API contract")
    write(SHEETS + f"/{draft_id}", {"state": "DRAFT", "revision": 0, "measurements": {},
          "scheduleOccurrenceId": str(occurrence)}, nurse, 503, method="PUT")
    check(call(SHEETS + f"/{draft_id}", token=nurse) == draft and call(appointment_url, token=nurse) == before,
          "A rejected linkage altered the appointment or its treatment draft")

    # Exercise only the database constraint in a rolled-back synthetic transaction.
    sql("treatment-db", "dialycore_treatment", f"""
        BEGIN;
        UPDATE dialysis_sessions SET schedule_occurrence_id = '{occurrence}' WHERE session_id = '{draft_id}';
        DO $$
        DECLARE violated_constraint text;
        BEGIN
            INSERT INTO dialysis_sessions
                (session_id, patient_id, kind, clinical_state, clinical_values, schedule_occurrence_id)
            VALUES ('{uuid4()}', '{patient}', 'PERFORMED', 'DRAFT', '{{}}', '{occurrence}');
            RAISE EXCEPTION 'Duplicate occurrence link was accepted';
        EXCEPTION WHEN unique_violation THEN
            GET STACKED DIAGNOSTICS violated_constraint = CONSTRAINT_NAME;
            IF violated_constraint <> 'dialysis_sessions_schedule_occurrence_unique' THEN
                RAISE;
            END IF;
        END;
        $$;
        ROLLBACK;
        """)
    stored = sql("treatment-db", "dialycore_treatment", f"""
        SELECT count(*), count(schedule_occurrence_id),
            NOT EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_attribute a
                ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
                WHERE c.conrelid = 'dialysis_sessions'::regclass AND c.contype = 'f'
                    AND a.attname = 'schedule_occurrence_id')
        FROM dialysis_sessions WHERE patient_id = '{patient}'
        """)
    check(stored == "1|0|t", "Treatment persisted an unverified occurrence or created a cross-service foreign key")
    print("Treatment occurrence groundwork passed. Rejected unverified links, preserved unlinked drafts and appointments, "
          "and verified PostgreSQL uniqueness without a foreign key.")


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("The Scheduling fixture requires disposable GitHub Actions databases.")
    nurse, physician, admin = (login(role)["accessToken"] for role in ("NURSE", "PHYSICIAN", "ADMIN"))
    ready(admin)
    call(ROOMS, token=nurse, expected=403)
    call(ROOMS, expected=401)
    grant_fixture_permissions()
    call(ROOMS, token=admin, expected=403)
    call(ROOMS, token=physician, expected=403)
    room = UUID(write(ROOMS, {"roomName": f"Demo last machine {uuid4()}", "machineCapacity": 1}, nurse)["roomId"])
    other_room = UUID(write(ROOMS, {"roomName": f"Demo revision room {uuid4()}", "machineCapacity": 2}, nurse)["roomId"])
    patient, other, inactive = (new_patient(nurse) for _ in range(3))
    sql("patient-db", "dialycore_patient", f"UPDATE patients SET status = 'TRANSFERRED' WHERE patient_id = '{inactive}'")
    today = datetime.now(timezone.utc).date()
    monday = today - timedelta(days=today.weekday() + 7)
    write(OCCURRENCES, book(room, UUID(int=0), today, "AM"), nurse, 422)
    write(OCCURRENCES, book(room, inactive, today, "AM"), nurse, 422)
    first, monday_id, wednesday_id, link = missed_and_replaced(nurse, patient, room, monday)
    verify_revision(nurse, first, patient, room, other_room, monday + timedelta(days=14))
    concurrent_last_slot(nurse, (patient, other), room, today + timedelta(days=15))
    verify_internal(nurse, physician, wednesday_id, patient)
    verify_storage(room, monday_id, wednesday_id, link, patient)
    verify_treatment_reference_guard(nurse, patient, UUID(link["replacementOccurrenceId"]))
    print("Scheduling demo passed. Verified eligibility, grants, protected lookup, independent PostgreSQL, "
          "concurrent capacity, conflicts without cancellation, Monday/Wednesday history, explicit replacement, "
          "recurrence rollback and versioning, and transactional audit.")


if __name__ == "__main__":
    main()
