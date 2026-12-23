"""Verify per-owner authorization, missing sources and durable report disclosure audit."""

import os
from datetime import datetime, timezone
from uuid import UUID, uuid4

from audit_check import wait_for
from laboratory_check import compose, sql
from orders_demo import new_patient
from scheduling_demo import write
from staff_demo import GATEWAY, call, check, login


def ready(url, token):
    try:
        call(url, token=token, expected=403)
    except RuntimeError as failed:
        if "returned 503, expected 403" not in str(failed):
            raise
        return False
    return True


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Reporting verification requires disposable CI databases")
    session = login("NURSE")
    nurse = session["accessToken"]
    actor = UUID(session["staff"]["staffId"])
    admin = login("ADMIN")["accessToken"]
    patient = new_patient(nurse)
    url = GATEWAY + f"/api/reports/patients/{patient}"
    wait_for(lambda: ready(url, nurse), "Reporting did not become reachable through Gateway")
    call(url, expected=401)
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT staff_id, 'reporting.patient.read', true FROM staff_accounts WHERE username IN ('demo-nurse','demo-admin')
        ON CONFLICT DO NOTHING
        """)
    call(url, token=admin, expected=403)
    call(GATEWAY + f"/api/reports/patients/{uuid4()}", token=nurse, expected=404)
    call(url + "/print", token=nurse, method="POST", expected=403)
    report = call(url, token=nurse)
    report_id = UUID(report["reportId"])
    sections = report["sections"]
    check(sections["treatments"]["status"] == "AVAILABLE" and sections["treatments"]["records"] == []
          and sections["dialysisAdequacy"]["records"] is None, "Reporting conflated empty and unavailable records")
    check(sql("audit-db", "dialycore_audit", f"""
        SELECT count(*) FROM audit_event WHERE event_id = '{report_id}' AND actor_user_id = '{actor}'
            AND patient_id = '{patient}' AND source_service = 'reporting-service' AND action = 'REPORT_GENERATED'
            AND metadata = '{{}}'::jsonb;
        """) == "1", "Durable report audit was missing or included clinical values")
    timestamp = datetime.now(timezone.utc).isoformat()
    serology = write(GATEWAY + "/api/viral-serologies", {"patientId": str(patient), "testMarker": "HBsAg",
                     "collectedAt": timestamp, "laboratoryName": "Synthetic reporting fixture"}, nurse)["serologyId"]
    write(GATEWAY + f"/api/viral-serologies/{serology}/results",
          {"result": "UNKNOWN", "reportedAt": timestamp}, nurse)
    check(call(url, token=nurse)["sections"]["serology"]["records"][0]["serologyId"] == serology
          and call(url + f"/history/serology-results/{serology}", token=nurse)["section"]["records"][0]["result"] == "UNKNOWN",
          "Confirmed owner history was not included")
    other = new_patient(nurse)
    call(GATEWAY + f"/api/reports/patients/{other}/history/serology-results/{serology}", token=nurse, expected=404)
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT staff_id, 'reporting.export', true FROM staff_accounts WHERE username = 'demo-nurse'
        ON CONFLICT DO NOTHING
        """)
    print_view = UUID(call(url + "/print", token=nurse, method="POST")["reportId"])
    check(sql("audit-db", "dialycore_audit",
              f"SELECT action FROM audit_event WHERE event_id = '{print_view}'") == "REPORT_PRINT_REQUESTED",
          "Print request did not produce its own audit evidence")
    compose("stop", "laboratory-service")
    try:
        missing = call(url, token=nurse)["sections"]["investigations"]
        check(missing["status"] == "UNAVAILABLE" and missing["records"] is None,
              "A stopped owner was reported as an empty investigation list")
    finally:
        compose("start", "laboratory-service")
    compose("stop", "audit-service")
    try:
        call(url, token=nurse, expected=503)
    finally:
        compose("start", "audit-service")
    print("Patient Reporting passed. Verified owner authorization, nullable unavailable sections and fail-closed durable audit.")


if __name__ == "__main__":
    main()
