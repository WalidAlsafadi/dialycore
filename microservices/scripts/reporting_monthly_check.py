"""Check auditable, source-owned unit counts using isolated CI dates and accounts."""

import os
from subprocess import CalledProcessError
from datetime import date
from uuid import UUID, uuid4

from audit_check import wait_for
from laboratory_check import compose, sql
from orders_demo import new_patient
from scheduling_demo import OCCURRENCES, ROOMS, book, write
from staff_demo import GATEWAY, SHEETS, call, check, login
from vascular_access_demo import prepare_prescription


def audit_ready():
    try:
        return "UP" in compose("exec", "-T", "audit-service", "curl", "-fsS", "http://127.0.0.1:8086/actuator/health")
    except CalledProcessError:
        return False


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Unit reports require disposable CI databases")
    wait_for(audit_ready, "Audit did not recover after patient reporting checks")
    nurse, physician = (login(role)["accessToken"] for role in ("NURSE", "PHYSICIAN"))
    month = "2025-06"
    url = GATEWAY + f"/api/reports/unit/monthly/{month}"
    call(url, expected=401)
    call(url, token=nurse, expected=403)
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT staff_id, 'reporting.unit.read', true FROM staff_accounts WHERE username = 'demo-nurse'
        ON CONFLICT DO NOTHING
        """)
    call(GATEWAY + "/api/reports/unit/monthly/2025-13", token=nurse, expected=400)
    call(GATEWAY + f"/internal/reporting/treatment/monthly/{month}", token=nurse, expected=404)
    baseline = None

    def report_ready():
        nonlocal baseline
        try:
            baseline = call(url, token=nurse)
        except RuntimeError as failed:
            if "returned 503, expected 200" not in str(failed):
                raise
            return False
        return True

    wait_for(report_ready, "Monthly report could not confirm Audit recovery")
    check(baseline["appointments"]["status"] == "AVAILABLE" and baseline["treatments"]["status"] == "AVAILABLE",
          "The initial owner summaries were unavailable")
    patient = new_patient(nurse)
    room = UUID(write(ROOMS, {"roomName": f"Demo reporting {uuid4()}", "machineCapacity": 1}, nurse)["roomId"])
    monday = date(2025, 6, 2)
    occurrence = write(OCCURRENCES, book(room, patient, monday, "UNIT-FIXTURE"), nurse)
    write(OCCURRENCES + "/" + occurrence["occurrenceId"] + "/status",
          {"status": "MISSED", "reason": "Synthetic reporting fixture"}, nurse, 200, method="PATCH")
    prescription = prepare_prescription(patient, nurse, physician)
    sheet = write(SHEETS, {"patientId": str(patient)}, nurse)
    started = "2025-06-02T11:00:00Z"
    sheet_url = SHEETS + "/" + sheet["sessionId"]
    call(sheet_url, token=nurse, method="PUT",
         body={"revision": 0, "state": "IN_PROGRESS", "startedAt": started, "prescriptionVersionId": prescription,
               "measurements": {}})
    call(sheet_url, token=nurse, method="PUT",
         body={"revision": 1, "state": "COMPLETED", "startedAt": started, "endedAt": "2025-06-02T15:00:00Z",
               "measurements": {}})
    current = call(url, token=nurse)
    check(current["startInclusive"] == "2025-06-01" and current["endExclusive"] == "2025-07-01",
          "Month boundaries were not preserved")
    for section, metric in (("appointments", "missed"), ("treatments", "completed"), ("treatments", "unsignedFinished")):
        check(current[section]["metrics"][metric]["count"] == baseline[section]["metrics"][metric]["count"] + 1,
              f"Unit report lost or double-counted {metric}")
    check(current["unavailableMetrics"]["infections"]["count"] is None
          and current["unavailableMetrics"]["machineCapacityUtilization"]["denominator"] is None,
          "Unit report inferred unsupported measurements")
    compose("stop", "scheduling-service")
    try:
        partial = call(url, token=nurse)
        check(partial["appointments"]["status"] == "UNAVAILABLE" and partial["appointments"]["metrics"] is None
              and partial["treatments"]["metrics"] == current["treatments"]["metrics"], "Source downtime became a zero count")
    finally:
        compose("start", "scheduling-service")
    report = UUID(call(url + "/print", token=nurse, method="POST")["reportId"])
    check(sql("audit-db", "dialycore_audit",
              f"SELECT action FROM audit_event WHERE event_id = '{report}' AND patient_id IS NULL") == "REPORT_PRINT_REQUESTED",
          "Unit print audit did not persist")
    print("Monthly Reporting passed. Verified period boundaries, owner counts, missing metrics and audited print requests.")


if __name__ == "__main__":
    main()
