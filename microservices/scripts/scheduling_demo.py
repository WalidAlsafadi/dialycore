"""Verify Scheduling through Gateway and its independent disposable CI database."""

import json
import base64
import hashlib
import os
import ssl
import subprocess
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from threading import Barrier
from time import monotonic, sleep
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4

from orders_demo import ORDERS, new_patient
from staff_demo import GATEWAY, ROOT, SHEETS, call, check, login


ROOMS = GATEWAY + "/api/schedule-rooms"
SCHEDULES = GATEWAY + "/api/recurring-schedules"
OCCURRENCES = GATEWAY + "/api/schedule-occurrences"
EXCEPTIONS = GATEWAY + "/api/schedule-exceptions"


def compose(*args, stdin_text=None):
    return subprocess.check_output([
        "docker", "compose", "-f", str(ROOT / "compose.yml"), "-f", str(ROOT / "compose.staff.yml"),
        "-f", str(ROOT / "compose.orders.yml"), "-f", str(ROOT / "compose.scheduling.yml"),
        "-f", str(ROOT / "compose.workload.yml"),
        "-p", os.getenv("ORDERS_COMPOSE_PROJECT", "dialycore-staff"), *args,
    ], text=True, input=stdin_text).strip()


def sql(service, db, statement):
    return compose("exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", db, "-d", db, "-Atc", statement)


def write(url, body, token, expected=201, *, key=None, method=None):
    return call(url, body=body, token=token, key=key or uuid4(), expected=expected, method=method)


def ready(token, allowed=False):
    deadline = monotonic() + 90
    while True:
        try:
            call(ROOMS, token=token, expected=200 if allowed else 403)
            return
        except (RuntimeError, URLError):
            if monotonic() >= deadline:
                raise
            sleep(2)


def grant_fixture_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT a.staff_id, p.permission_code, true FROM staff_accounts a CROSS JOIN permissions p
        WHERE a.username = 'demo-nurse' AND p.permission_code IN
            ('scheduling.read', 'scheduling.book', 'scheduling.outcomes', 'scheduling.resources')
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


def workload_request(url, token=None, method="GET", certificate=True, data=None):
    cert = ["--cert", "/run/secrets/workload-treatment-crt", "--key", "/run/secrets/workload-treatment-key"]
    headers = f"Authorization: Bearer {token}\n" if token else ""
    payload = ["-H", "Content-Type: application/json", "--data-binary", json.dumps(data)] if data is not None else []
    output = compose("exec", "-T", "treatment-service", "curl", "-sS", "--max-time", "10",
                     "--cacert", "/run/secrets/workload-ca", *(cert if certificate else []),
                     "-X", method, "-H", "@-", *payload, "-w", "\nHTTP_STATUS=%{http_code}", url, stdin_text=headers)
    body, marker, status = output.rpartition("HTTP_STATUS=")
    check(marker and status.isdecimal(), "Workload call did not provide an HTTP status")
    return body, status


def issue_workload_token(issuer):
    body, status = workload_request(issuer, method="POST")
    check(status == "200", f"Treatment workload issuance returned {status}")
    payload = json.loads(body)
    check(payload["expiresIn"] == 60, "Workload token lifetime is incorrect")
    return payload["accessToken"]


def verify_internal(nurse, physician, occurrence, patient):
    internal = f"/internal/schedule-occurrences/{UUID(occurrence)}"
    call(OCCURRENCES + f"/{occurrence}", token=physician, expected=403)
    issuer_path = "/internal/workload-token"
    issuer = "https://identity-service:8443" + issuer_path
    lookup = "https://scheduling-service:8445" + internal
    call(GATEWAY + issuer_path, method="POST", expected=404)
    call(GATEWAY + internal, token=nurse, expected=404)

    pki = Path(os.environ["WORKLOAD_PKI_DIR"])
    certificate = ssl.PEM_cert_to_DER_cert((pki / "treatment-service.crt").read_text())
    thumbprint = base64.urlsafe_b64encode(hashlib.sha256(certificate).digest()).decode().rstrip("=")
    sql("identity-db", "dialycore_identity", f"""
        INSERT INTO workload_credential (certificate_thumbprint, workload_id)
        VALUES ('{thumbprint}', 'treatment-service')
        """)

    check(workload_request(issuer, method="POST", certificate=False)[1] == "401",
          "Identity issued a service token without a client certificate")
    unauthorized_pem = (pki / "unregistered-workload.crt").read_text() + (pki / "unregistered-workload.key").read_text()
    unauthorized_status = compose("exec", "-T", "treatment-service", "sh", "-ec", """
        umask 077
        pem="$(mktemp)"
        trap 'rm -f -- "$pem"' EXIT
        cat > "$pem"
        curl -sS --max-time 10 --cacert /run/secrets/workload-ca --cert "$pem" --key "$pem" \
            -X POST -o /dev/null -w '%{http_code}' "$1"
        """, "fixture", issuer, stdin_text=unauthorized_pem)
    check(unauthorized_status == "401", "Identity issued a token to an unregistered workload")

    token = issue_workload_token(issuer)
    issued = monotonic()
    body, status = workload_request(lookup, token=token)
    check(status == "200" and json.loads(body)["patientId"] == str(patient) and
          set(json.loads(body)) == {"occurrenceId", "patientId", "appointmentDate", "period", "status"},
          "Protected internal lookup did not return its minimal verified reference")
    check(workload_request(lookup, token=token, certificate=False)[1] == "401" and
          workload_request(lookup, token=nurse)[1] == "401" and workload_request(lookup)[1] == "401",
          "Private lookup accepted a bearer without its client certificate, staff token, or missing token")
    parts = token.split(".")
    parts[2] = ("A" if parts[2][0] != "A" else "B") + parts[2][1:]
    check(workload_request(lookup, token=".".join(parts))[1] == "401", "Lookup accepted an invalid signature")
    check(workload_request("https://scheduling-service:8445/api/schedule-rooms", token=token)[1] == "401",
          "Workload token acquired public Scheduling access")
    call(GATEWAY + internal, token=token, expected=401)
    audit = sql("scheduling-db", "dialycore_scheduling", f"""
        SELECT count(*) FROM outbox_event WHERE payload->>'entity_id' = '{UUID(occurrence)}'
          AND payload->>'actor_type' = 'SERVICE' AND payload->>'actor_name_snapshot' = 'treatment-service'
          AND NOT (payload ? 'actor_user_id')
        """)
    check(audit == "1", "The private read was not audited as a workload")

    sleep(max(0, 61 - (monotonic() - issued)))
    check(workload_request(lookup, token=token)[1] == "401", "Lookup accepted an expired workload token")
    return thumbprint, issuer, lookup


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


def attendance_status(url, nurse, accept):
    deadline = monotonic() + 70
    while True:
        status = call(url + "/attendance-delivery", token=nurse)
        if accept(status):
            return status
        if monotonic() >= deadline:
            raise RuntimeError(f"Attendance delivery did not reach expected state: {status['status']}, {status['reason']}")
        sleep(1)


def grant_attendance(thumbprint, enabled):
    if enabled:
        sql("identity-db", "dialycore_identity", f"""
            INSERT INTO workload_credential_scope (certificate_thumbprint, scope)
            VALUES ('{thumbprint}', 'scheduling.attendance.confirm') ON CONFLICT DO NOTHING
            """)
    else:
        sql("identity-db", "dialycore_identity", f"""
            DELETE FROM workload_credential_scope WHERE certificate_thumbprint = '{thumbprint}'
                AND scope = 'scheduling.attendance.confirm'
            """)


def verify_delivery_protocol(nurse, patient, occurrence, draft, result, credential):
    _, issuer, lookup = credential
    source = sql("treatment-db", "dialycore_treatment", f"""
        SELECT json_build_object('eventId', event_id, 'occurrenceId', occurrence_id, 'patientId', patient_id,
            'treatmentSessionId', treatment_session_id, 'nurseId', nurse_id)
        FROM treatment_attendance_delivery WHERE event_id = '{UUID(result["eventId"])}'
        """)
    event = json.loads(source)
    check(event["treatmentSessionId"] == draft["sessionId"] and event["patientId"] == str(patient),
          "Durable source event lost its treatment or patient reference")
    endpoint = "https://scheduling-service:8445/internal/attendance-confirmations"
    token = issue_workload_token(issuer + "/attendance")
    lookup_token = issue_workload_token(issuer)
    check(workload_request(endpoint, token=lookup_token, method="POST", data=event)[1] == "403" and
          workload_request(lookup, token=token)[1] == "403" and
          workload_request(endpoint, token=nurse, method="POST", data=event)[1] == "401",
          "Attendance and lookup scopes or staff tokens were not isolated")
    call(GATEWAY + "/internal/attendance-confirmations", key=uuid4(), body=event, token=nurse, expected=404)
    callback = "https://treatment-service:8442/internal/treatment-attendance-events/" + event["eventId"]
    _, callback_status = workload_request(callback)
    check(callback_status in {"401", "403"}, f"Unauthorized Treatment event callback returned {callback_status}")
    for field in ("treatmentSessionId", "patientId", "eventId"):
        check(workload_request(endpoint, token=token, method="POST", data={**event, field: str(uuid4())})[1] == "422",
              f"Scheduling accepted a forged attendance {field}")
    body, status = workload_request(endpoint, token=token, method="POST", data=event)
    check(status == "200" and json.loads(body)["outcome"] == "CONFIRMED", "A repeated delivery was not acknowledged")
    audit = sql("scheduling-db", "dialycore_scheduling", f"""
        SELECT count(*) FROM outbox_event WHERE event_type = 'OCCURRENCE_ATTENDED'
          AND payload->>'entity_id' = '{occurrence}' AND payload->>'actor_type' = 'SERVICE'
          AND payload->>'actor_name_snapshot' = 'treatment-service'
          AND payload->'metadata'->>'initiating_nurse_id' = '{UUID(event["nurseId"])}'
          AND payload->'metadata'->>'treatment_session_id' = '{UUID(draft["sessionId"])}'
          AND published_at IS NULL
        """)
    check(audit == "1", "Duplicate attendance changed the Audit outbox or lost service and nurse attribution")


def verify_treatment_linkage(nurse, physician, patient, other, room, today, occurrence, ineligible, credential):
    body = {"patientId": str(patient)}
    linked_body = {**body, "scheduleOccurrenceId": str(occurrence)}
    write(SHEETS, {**linked_body, "patientId": str(other)}, nurse, 422)
    write(SHEETS, linked_body, physician, 403)
    for invalid in (*ineligible, UUID(int=0)):
        write(SHEETS, {**body, "scheduleOccurrenceId": str(invalid)}, nurse, 422)
    key = uuid4()
    draft = write(SHEETS, linked_body, nurse, key=key)
    check(draft["scheduleOccurrenceId"] == str(occurrence), "Treatment did not persist the verified reference")
    check(write(SHEETS, linked_body, nurse, key=key) == draft, "Linked creation did not replay the original draft")
    write(SHEETS, body, nurse, 409, key=key)
    write(SHEETS, linked_body, nurse, 409)
    unlinked = write(SHEETS, body, nurse)
    check("scheduleOccurrenceId" not in unlinked, "Unlinked staff payload changed")
    unlinked_url = SHEETS + "/" + unlinked["sessionId"]
    call(unlinked_url + "/attendance-delivery", token=nurse, expected=404)
    draft_update = {"state": "DRAFT", "revision": 0, "measurements": {}}
    write(unlinked_url, {**draft_update, "scheduleOccurrenceId": str(occurrence)}, nurse, 409, method="PUT")

    cancelled = UUID(write(OCCURRENCES, book(room, patient, today, "CANCELLED-FIXTURE"), nurse)["occurrenceId"])
    blocked = write(SHEETS, {**body, "scheduleOccurrenceId": str(cancelled)}, nurse)
    write(OCCURRENCES + f"/{cancelled}/status", {"status": "CANCELLED", "reason": "Synthetic cancellation"},
          nurse, 200, method="PATCH")
    write(SHEETS, {**body, "scheduleOccurrenceId": str(cancelled)}, nurse, 422)
    pending = UUID(write(OCCURRENCES, book(room, patient, today, "OUTAGE-FIXTURE"), nurse)["occurrenceId"])
    attached = write(unlinked_url, {**draft_update, "scheduleOccurrenceId": str(pending)}, nurse, 200, method="PUT")
    check(attached["scheduleOccurrenceId"] == str(pending), "Existing draft attachment was not saved")
    write(unlinked_url, {**draft_update, "revision": 1, "scheduleOccurrenceId": str(occurrence)}, nurse, 409, method="PUT")

    prescription = write(ORDERS, {**body, "settings": {"dryWeightKg": 70, "orderedDurationHours": 4,
                         "frequencyPerWeek": 3, "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400,
                         "dialyzerType": "Synthetic integration fixture"}}, physician)
    order = ORDERS + "/" + prescription["versionId"]
    write(order + "/issue", {}, physician, 200)
    draft_url = SHEETS + "/" + draft["sessionId"]
    start = {"revision": 0, "state": "IN_PROGRESS", "startedAt": f"{today}T08:00:00Z",
             "measurements": {}, "prescriptionVersionId": prescription["versionId"]}
    write(draft_url, start, nurse, 422, method="PUT")
    write(order + "/acknowledgments", {}, nurse, 200)
    write(SHEETS + "/" + blocked["sessionId"], start, nurse, 422, method="PUT")
    thumbprint, issuer, lookup = credential
    check(workload_request(issuer + "/attendance", method="POST")[1] == "401",
          "Attendance permission was granted by default")
    grant_attendance(thumbprint, True)
    started = write(draft_url, start, nurse, 200, method="PUT")
    check(started["scheduleOccurrenceId"] == str(occurrence) and started["state"] == "IN_PROGRESS",
          "Treatment start did not retain the revalidated occurrence")
    delivered = attendance_status(draft_url, nurse, lambda row: row["status"] == "DELIVERED")
    check(call(OCCURRENCES + f"/{occurrence}", token=nurse)["status"] == "ATTENDED", "Attendance was not automatic")
    verify_delivery_protocol(nurse, patient, occurrence, draft, delivered, credential)
    completed = write(draft_url, {"revision": 1, "state": "COMPLETED", "startedAt": start["startedAt"],
                      "endedAt": f"{today}T12:00:00Z", "measurements": {"notes": "Synthetic historical sheet"}},
                      nurse, 200, method="PUT")
    signed = write(draft_url + "/sign", {"revision": completed["revision"]}, nurse, 200)
    check(call(OCCURRENCES + f"/{occurrence}", token=nurse)["status"] == "ATTENDED", "Completion reversed attendance")

    active_start = {**start, "revision": attached["revision"]}
    grant_attendance(thumbprint, False)
    write(unlinked_url, active_start, nurse, 200, method="PUT")
    first_attempt = attendance_status(unlinked_url, nurse, lambda row: row["reason"] == "DELIVERY_UNAVAILABLE")
    recovered_occurrence = write(OCCURRENCES, book(room, patient, today, "RECOVERY-FIXTURE"), nurse)["occurrenceId"]
    recovered = write(SHEETS, {**body, "scheduleOccurrenceId": recovered_occurrence}, nurse)
    recovered_url = SHEETS + "/" + recovered["sessionId"]
    write(recovered_url, start, nurse, 200, method="PUT")
    compose("stop", "scheduling-service")
    try:
        attendance_status(unlinked_url, nurse, lambda row: row["attempts"] > first_attempt["attempts"]
                          and row["reason"] == "DELIVERY_UNAVAILABLE")
        check(call(unlinked_url, token=nurse)["state"] == "IN_PROGRESS", "An outage reversed the committed Treatment start")
    finally:
        compose("up", "-d", "--wait", "--wait-timeout", "120", "--no-deps", "scheduling-service")
    ready(nurse, allowed=True)
    write(OCCURRENCES + f"/{pending}/status", {"status": "CANCELLED", "reason": "Cancelled during delivery outage"},
          nurse, 200, method="PATCH")
    grant_attendance(thumbprint, True)
    conflict = attendance_status(unlinked_url, nurse, lambda row: row["status"] == "CONFLICT")
    check(conflict["reason"] == "OCCURRENCE_CANCELLED" and
          call(OCCURRENCES + f"/{pending}", token=nurse)["status"] == "CANCELLED",
          "Retry overwrote a cancellation or did not expose a conflict")
    attendance_status(recovered_url, nurse, lambda row: row["status"] == "DELIVERED")
    write(recovered_url, {"revision": 1, "state": "TERMINATED_EARLY", "startedAt": start["startedAt"],
          "endedAt": f"{today}T09:00:00Z", "terminationReason": "Synthetic early termination", "measurements": {}},
          nurse, 200, method="PUT")
    check(call(OCCURRENCES + f"/{recovered_occurrence}", token=nurse)["status"] == "ATTENDED",
          "Early termination reversed attendance")
    revoked_occurrence = write(OCCURRENCES, book(room, patient, today, "REVOCATION-FIXTURE"), nurse)["occurrenceId"]
    revoked = write(SHEETS, {**body, "scheduleOccurrenceId": revoked_occurrence}, nurse)
    revoked_url = SHEETS + "/" + revoked["sessionId"]
    issued = issue_workload_token(issuer)
    sql("identity-db", "dialycore_identity",
        f"UPDATE workload_credential SET revoked_at = CURRENT_TIMESTAMP WHERE certificate_thumbprint = '{thumbprint}'")
    check(workload_request(lookup, token=issued)[1] == "401" and workload_request(issuer, method="POST")[1] == "401",
          "Revocation did not block an issued token and new issuance")
    write(revoked_url, start, nurse, 503, method="PUT")
    check(call(revoked_url, token=nurse) == revoked and call(draft_url, token=nurse) == signed,
          "Revocation changed a draft or signed history")
    stored = sql("treatment-db", "dialycore_treatment", f"""
        SELECT count(*), count(schedule_occurrence_id),
            NOT EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_attribute a
                ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
                WHERE c.conrelid = 'dialysis_sessions'::regclass AND c.contype = 'f'
                    AND a.attname = 'schedule_occurrence_id')
        FROM dialysis_sessions WHERE patient_id = '{patient}'
        """)
    check(stored == "5|5|t", "Failed links persisted or Treatment created a cross-service foreign key")
    print("Automatic attendance passed. Verified linked-start delivery, independent Audit outbox, scope isolation, "
          "forged and repeated events, retry recovery, visible cancellation conflict, revocation and historical outcomes.")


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
    credential = verify_internal(nurse, physician, wednesday_id, patient)
    verify_storage(room, monday_id, wednesday_id, link, patient)
    changed = write(OCCURRENCES, book(other_room, patient, today, "CHANGE-FIXTURE"), nurse)["occurrenceId"]
    write(EXCEPTIONS, {"occurrenceId": changed, "roomId": str(other_room),
                       "appointmentDate": today.isoformat(), "period": "REPLACEMENT-FIXTURE",
                       "reason": "Synthetic reschedule"}, nurse)
    verify_treatment_linkage(nurse, physician, patient, other, other_room, today, UUID(link["replacementOccurrenceId"]),
                             (monday_id, wednesday_id, changed), credential)
    print("Scheduling demo passed. Verified eligibility, grants, protected lookup, independent PostgreSQL, "
          "concurrent capacity, conflicts without cancellation, Monday/Wednesday history, explicit replacement, "
          "recurrence rollback and versioning, and transactional audit.")


if __name__ == "__main__":
    main()
