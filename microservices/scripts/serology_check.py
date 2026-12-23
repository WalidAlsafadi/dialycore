"""Verify staff recording of synthetic serology records on the disposable CI stack."""

import os
from datetime import datetime, timezone
from uuid import UUID, uuid4

from laboratory_check import lab, sql
from orders_demo import new_patient
from scheduling_demo import write
from staff_demo import GATEWAY, PATIENTS, call, check, login

SEROLOGIES = GATEWAY + "/api/viral-serologies"


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Serology checks require disposable CI databases")
    nurse_session, physician_session = login("NURSE"), login("PHYSICIAN")
    nurse, physician = nurse_session["accessToken"], physician_session["accessToken"]
    nurse_id, physician_id = (UUID(session["staff"]["staffId"]) for session in (nurse_session, physician_session))
    patient = new_patient(nurse)
    history = SEROLOGIES + f"?patientId={patient}"
    timestamp = datetime.now(timezone.utc).isoformat()
    sample = {"patientId": str(patient), "testMarker": "HBsAg", "collectedAt": timestamp, "laboratoryName": "Synthetic lab"}
    call(history, expected=401)
    call(history, token=nurse, expected=403)
    write(SEROLOGIES, sample, nurse, 403)
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE (s.username = 'demo-nurse' AND p.permission_code IN ('laboratory.serology.read', 'laboratory.serology.create'))
           OR (s.username = 'demo-physician' AND p.permission_code IN ('laboratory.serology.read', 'laboratory.serology.correct'))
        ON CONFLICT DO NOTHING
        """)
    write(SEROLOGIES, sample, physician, 403)
    write(SEROLOGIES, {**sample, "testMarker": "Combined panel"}, nurse, 400)
    write(SEROLOGIES, {**sample, "patientId": str(uuid4())}, nurse, 422)
    key = uuid4()
    first = write(SEROLOGIES, sample, nurse, key=key)
    check(first["createdByUserId"] == str(nurse_id) and write(SEROLOGIES, sample, nurse, key=key) == first,
          "Serology registration attribution or replay changed")
    write(SEROLOGIES, {**sample, "testMarker": "HIV"}, nurse, 409, key=key)
    second = write(SEROLOGIES, {**sample, "testMarker": "anti-HCV"}, nurse)
    write(SEROLOGIES, {**sample, "testMarker": "HIV"}, nurse)
    serology = UUID(first["serologyId"])
    results = SEROLOGIES + f"/{serology}/results"
    value = {"result": "UNKNOWN", "reportedAt": timestamp}
    initial = write(results, value, nurse)
    check(initial["recordedByUserId"] == str(nurse_id) and initial["result"] == "UNKNOWN", "Initial result changed")
    initial_id = UUID(initial["versionId"])
    correction_url = results + f"/{initial_id}/corrections"
    correction = {"result": {**value, "result": "NEGATIVE"}, "correctionReason": "Synthetic correction"}
    write(correction_url, correction, nurse, 403)
    write(correction_url, {**correction, "correctionReason": ""}, physician, 400)
    write(SEROLOGIES + f"/{second['serologyId']}/results/{initial_id}/corrections", correction, physician, 404)
    lab("""
        ALTER TABLE outbox_event ADD CONSTRAINT ci_serology_audit_failure
        CHECK (event_type <> 'SEROLOGY_RESULT_CORRECTED') NOT VALID
        """)
    correction_key = uuid4()
    try:
        write(correction_url, correction, physician, 503, key=correction_key)
        check(call(results, token=physician) == [initial], "Failed audit left an extra serology version")
    finally:
        lab("ALTER TABLE outbox_event DROP CONSTRAINT ci_serology_audit_failure")
    revised = write(correction_url, correction, physician, key=correction_key)
    check(revised["versionNumber"] == 2 and revised["result"] == "NEGATIVE"
          and revised["recordedByUserId"] == str(physician_id)
          and write(correction_url, correction, physician, key=correction_key) == revised,
          "Correction or idempotent replay changed an approved result")
    write(correction_url, correction, physician, 409)
    call(f"{PATIENTS}/{patient}/status", token=nurse, method="PATCH",
         body={"status": "TEMPORARILY_INACTIVE", "reason": "Synthetic history fixture"})
    write(SEROLOGIES, sample, nurse, 422)
    listing = call(history, token=physician)
    check({item["testMarker"] for item in listing} == {"HBsAg", "anti-HCV", "HIV"} and len(listing) == 3
          and call(history + "&limit=1&offset=1", token=physician) == listing[1:2]
          and call(results + f"/{initial_id}", token=physician) == initial
          and call(results, token=physician) == [revised, initial], "Historical serology or pagination changed")
    stats = lab(f"""
        SELECT (SELECT count(*) FROM serology_result_version WHERE serology_id = '{serology}'),
               count(*) FILTER (WHERE event_type = 'SEROLOGY_CREATED'),
               count(*) FILTER (WHERE event_type = 'SEROLOGY_RESULT_CORRECTED'),
               bool_and(published_at IS NULL AND payload::text !~ 'Synthetic|UNKNOWN|NEGATIVE|HBsAg|anti-HCV|HIV')
        FROM outbox_event WHERE payload->>'patient_id' = '{patient}';
        """)
    check(stats == "2|3|1|t", f"Serology audit or history did not match ({stats})")
    lab(f"""
        DO $$
        BEGIN
            BEGIN
                UPDATE serology_result_version SET result = 'Tampered' WHERE version_id = '{initial_id}';
                RAISE EXCEPTION 'Serology history was mutable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                INSERT INTO serology_result_version (version_id, serology_id, version_number, result,
                    reported_at, recorded_by_user_id, request_key)
                VALUES (gen_random_uuid(), '{serology}', 1, 'UNKNOWN',
                    CURRENT_TIMESTAMP, '{nurse_id}', gen_random_uuid());
                RAISE EXCEPTION 'Duplicate serology version was accepted';
            EXCEPTION WHEN unique_violation THEN NULL;
            END;
        END $$;
        """)
    print("Viral Serology passed. Verified individual markers, authorization, version history, audit rollback and Patient eligibility.")


if __name__ == "__main__":
    main()
