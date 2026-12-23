"""Verify manual Laboratory records on the disposable Linux staff stack."""

import os
import subprocess
from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

from audit_check import wait_for
from orders_demo import new_patient
from scheduling_demo import write
from staff_demo import GATEWAY, PATIENTS, ROOT, call, check, login

INVESTIGATIONS = GATEWAY + "/api/lab-investigations"


def compose(*args):
    overlays = ("staff", "orders", "scheduling", "workload", "audit", "laboratory")
    flags = [part for profile in overlays for part in ("-f", str(ROOT / f"compose.{profile}.yml"))]
    return subprocess.check_output(["docker", "compose", "-f", str(ROOT / "compose.yml"), *flags,
                                    "-p", os.environ["ORDERS_COMPOSE_PROJECT"], *args],
                                   text=True, timeout=120).strip()


def sql(service, database, statement):
    return compose("exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", database,
                   "-d", database, "-Atc", statement)


def lab(statement):
    return sql("laboratory-db", "dialycore_laboratory", statement)


def route_ready(url, token):
    try:
        call(url, token=token, expected=403)
    except RuntimeError as failure:
        if "returned 503, expected 403" not in str(failure):
            raise
        return False
    return True


def grant_test_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE (s.username = 'demo-nurse' AND p.permission_code IN ('laboratory.read', 'laboratory.create'))
           OR (s.username = 'demo-physician' AND p.permission_code IN ('laboratory.read', 'laboratory.correct'))
        ON CONFLICT DO NOTHING
        """)


def verify_rollback(url, item, numeric, nurse):
    key = uuid4()
    lab("""
        ALTER TABLE outbox_event ADD CONSTRAINT ci_force_lab_audit_failure
        CHECK (event_type NOT IN ('RESULT_RECORDED', 'RESULTS_READ')) NOT VALID
        """)
    try:
        write(url, numeric, nurse, 503, key=key)
        call(url, token=nurse, expected=503)
        count = lab(f"SELECT count(*) FROM lab_result_version WHERE investigation_id = '{item}'")
        check(count == "0", "Audit failure left a result or consumed its key")
    finally:
        lab("ALTER TABLE outbox_event DROP CONSTRAINT ci_force_lab_audit_failure")
    return write(url, numeric, nurse, key=key)


def verify_database(patient, investigation, corrected, actor):
    counts = lab(f"""
        SELECT current_database(),
               to_regclass('public.patients') IS NULL AND to_regclass('public.dialysis_sessions') IS NULL
                   AND to_regclass('public.audit_event') IS NULL,
               (SELECT count(*) FROM lab_result_version WHERE investigation_id = '{investigation}'),
               count(*) FILTER (WHERE event_type IN ('INVESTIGATION_CREATED', 'RESULT_RECORDED')),
               count(*) FILTER (WHERE event_type = 'RESULT_CORRECTED' AND payload->>'actor_user_id' = '{actor}'
                                      AND payload->>'entity_id' = '{corrected}'),
               count(*) FILTER (WHERE event_type IN ('RESULTS_READ', 'RESULT_READ', 'INVESTIGATIONS_READ')) >= 3,
               bool_and(published_at IS NULL AND payload::text !~ 'Synthetic|NEGATIVE|UNKNOWN|DEMO-HOSP')
        FROM outbox_event WHERE payload->>'patient_id' = '{patient}'
        """)
    check(counts == "dialycore_laboratory|t|2|4|1|t|t", f"Unexpected Laboratory storage or audit evidence ({counts})")
    lab(f"""
        DO $$
        BEGIN
            BEGIN
                UPDATE lab_result_version SET qualitative_result = 'Tampered' WHERE version_id = '{corrected}';
                RAISE EXCEPTION 'Result history was editable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                DELETE FROM lab_result_version WHERE version_id = '{corrected}';
                RAISE EXCEPTION 'Result history was deletable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                INSERT INTO lab_result_version (version_id, investigation_id, version_number, result_status, reported_at,
                    recorded_by_user_id, request_key)
                VALUES (gen_random_uuid(), '{investigation}', 1, 'FINAL', CURRENT_TIMESTAMP, '{actor}', gen_random_uuid());
                RAISE EXCEPTION 'Duplicate version was accepted';
            EXCEPTION WHEN unique_violation THEN NULL;
            END;
        END $$;
        """)
    check(sql("patient-db", "dialycore_patient", "SELECT to_regclass('public.lab_investigation') IS NULL") == "t"
          and sql("treatment-db", "dialycore_treatment", "SELECT to_regclass('public.lab_result_version') IS NULL") == "t",
          "Laboratory tables were found in a clinical source database")


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Laboratory verification requires disposable CI databases")
    nurse_session, physician_session = login("NURSE"), login("PHYSICIAN")
    nurse, physician = nurse_session["accessToken"], physician_session["accessToken"]
    nurse_id, physician_id = (UUID(s["staff"]["staffId"]) for s in (nurse_session, physician_session))
    admin = login("ADMIN")["accessToken"]
    patient = new_patient(nurse)
    now = datetime.now(timezone.utc)
    request = {"patientId": str(patient), "testCode": "SYNTH", "testName": "Synthetic test",
               "specimen": "Synthetic specimen", "laboratoryName": "Synthetic laboratory",
               "collectedAt": (now - timedelta(minutes=15)).isoformat()}
    history = INVESTIGATIONS + f"?patientId={patient}"
    wait_for(lambda: route_ready(history, nurse), "Gateway did not discover Laboratory")
    call(history, expected=401)
    write(INVESTIGATIONS, request, nurse, 403)
    grant_test_permissions()
    call(history, token=admin, expected=403)
    write(INVESTIGATIONS, request, physician, 403)
    write(INVESTIGATIONS, {**request, "patientId": str(uuid4())}, nurse, 422)
    write(INVESTIGATIONS, {**request, "testCode": ""}, nurse, 400)
    call(INVESTIGATIONS, body=request, token=nurse, expected=400)

    compose("stop", "audit-service")
    try:
        key = uuid4()
        investigation = write(INVESTIGATIONS, request, nurse, key=key)
        check(investigation["createdByUserId"] == str(nurse_id), "Investigation actor was not verified")
        check(write(INVESTIGATIONS, request, nurse, key=key) == investigation, "Investigation retry changed identity")
        write(INVESTIGATIONS, {**request, "testName": "Different synthetic test"}, nurse, 409, key=key)
        second = write(INVESTIGATIONS, {**request, "testCode": "SYNTH-NUM"}, nurse)
        investigation_id, second_id = UUID(investigation["investigationId"]), UUID(second["investigationId"])
        url, second_url = (INVESTIGATIONS + f"/{item}" for item in (investigation_id, second_id))
        results, numeric_results = url + "/results", second_url + "/results"
        check(call(url, token=physician) == investigation, "Investigation detail changed")

        unknown = {"qualitativeResult": "UNKNOWN", "resultStatus": "PRELIMINARY", "reportedAt": now.isoformat()}
        write(results, {**unknown, "resultStatus": "CORRECTED"}, nurse, 400)
        unknown_key = uuid4()
        initial = write(results, unknown, nurse, key=unknown_key)
        check(initial["versionNumber"] == 1 and initial["recordedByUserId"] == str(nurse_id)
              and initial["qualitativeResult"] == "UNKNOWN", "Initial qualitative result was altered")
        check(write(results, unknown, nurse, key=unknown_key) == initial, "Initial result retry created a version")
        write(results, unknown, nurse, 409)
        initial_url = results + "/" + initial["versionId"]
        correction_url = initial_url + "/corrections"
        correction = {"result": {**unknown, "qualitativeResult": "NEGATIVE", "resultStatus": "FINAL"},
                      "correctionReason": "Synthetic correction reason"}
        write(correction_url, correction, nurse, 403)
        write(correction_url, {**correction, "correctionReason": " "}, physician, 400)
        write(numeric_results + "/" + initial["versionId"] + "/corrections", correction, physician, 404)
        correction_key = uuid4()
        corrected = write(correction_url, correction, physician, key=correction_key)
        check(corrected["versionNumber"] == 2 and corrected["recordedByUserId"] == str(physician_id)
              and corrected["qualitativeResult"] == "NEGATIVE", "Correction lost version, value or attribution")
        check(write(correction_url, correction, physician, key=correction_key) == corrected,
              "Correction retry created a second version")
        write(correction_url, correction, physician, 409)
        check(call(initial_url, token=nurse) == initial and call(results, token=nurse) == [corrected, initial],
              "The original UNKNOWN value did not survive correction")
        check(call(results + "?limit=1&offset=1", token=nurse) == [initial], "Result history pagination changed ordering")

        numeric = {"numericResult": 12.5, "unit": "synthetic-unit", "resultStatus": "FINAL", "reportedAt": now.isoformat()}
        stored = verify_rollback(numeric_results, second_id, numeric, nurse)
        check(stored["numericResult"] == 12.5 and stored["unit"] == "synthetic-unit", "Numeric result or unit changed")
        call(f"{PATIENTS}/{patient}/status", token=nurse, method="PATCH",
             body={"status": "TEMPORARILY_INACTIVE", "reason": "Synthetic laboratory history"})
        write(INVESTIGATIONS, request, nurse, 422)
        write(results + "/" + corrected["versionId"] + "/corrections", correction, physician, 422)
        listing = call(history, token=nurse)
        check(len(listing) == 2 and call(history + "&limit=1&offset=1", token=nurse) == listing[1:]
              and call(initial_url, token=nurse) == initial, "Inactive patient history disappeared")
        verify_database(patient, investigation_id, UUID(corrected["versionId"]), physician_id)
    finally:
        compose("start", "audit-service")
    print("Laboratory passed. Verified discovery, staff access, numeric and qualitative values, versioned corrections, "
          "inactive history, replay, audit rollback and independent PostgreSQL while Central Audit was offline.")


if __name__ == "__main__":
    main()
