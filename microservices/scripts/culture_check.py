"""Verify manual Culture and report-version records with disposable CI fixtures."""

import os
from datetime import datetime, timezone
from uuid import UUID, uuid4

from laboratory_check import lab, sql
from orders_demo import new_patient
from scheduling_demo import write
from staff_demo import GATEWAY, PATIENTS, SHEETS, call, check, login

CULTURES = GATEWAY + "/api/lab-cultures"


def grant_fixture():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE (s.username = 'demo-nurse' AND p.permission_code IN ('laboratory.culture.read', 'laboratory.culture.create'))
           OR (s.username = 'demo-physician' AND p.permission_code IN ('laboratory.culture.read', 'laboratory.culture.correct'))
        ON CONFLICT DO NOTHING
        """)


def assert_persistence(patient, culture, session, original, revised):
    exposure = sql("treatment-db", "dialycore_treatment", f"""
        SELECT count(*) FROM treatment_audit_outbox WHERE session_id = '{session}'
            AND action = 'SHEET_LABORATORY_REFERENCE_READ';
        """)
    check(int(exposure) >= 1, "Treatment reference release was not audited")
    evidence = lab(f"""
        SELECT (SELECT count(*) FROM culture_report_version WHERE culture_id = '{culture}'),
               (SELECT count(*) FROM culture_susceptibility WHERE report_version_id = '{original}'),
               (SELECT count(*) FROM culture_susceptibility WHERE report_version_id = '{revised}'),
               count(*) FILTER (WHERE event_type = 'CULTURE_CREATED'),
               count(*) FILTER (WHERE event_type = 'CULTURE_REPORT_RECORDED'),
               count(*) FILTER (WHERE event_type = 'CULTURE_REPORT_CORRECTED'),
               bool_and(published_at IS NULL AND payload::text !~ 'Synthetic|UNKNOWN|NEGATIVE')
        FROM outbox_event WHERE payload->>'patient_id' = '{patient}';
        """)
    check(evidence == "2|2|1|2|2|1|t", f"Culture history or Audit evidence differed ({evidence})")
    lab(f"""
        DO $$
        BEGIN
            BEGIN
                DELETE FROM culture_susceptibility WHERE report_version_id = '{original}';
                RAISE EXCEPTION 'Susceptibilities could be deleted';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                UPDATE culture_report_version SET culture_result = 'Tampered' WHERE version_id = '{original}';
                RAISE EXCEPTION 'Report history was mutable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                INSERT INTO culture_susceptibility (susceptibility_id, report_version_id, antimicrobial_name,
                    interpretation, entry_index)
                VALUES (gen_random_uuid(), gen_random_uuid(), 'Synthetic label', 'I', 0);
                RAISE EXCEPTION 'Susceptibility was orphaned';
            EXCEPTION WHEN foreign_key_violation THEN NULL;
            END;
        END $$;
        """)


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Culture verification requires disposable CI databases")
    nurse_session, physician_session = login("NURSE"), login("PHYSICIAN")
    nurse, physician = nurse_session["accessToken"], physician_session["accessToken"]
    nurse_id, physician_id = (UUID(s["staff"]["staffId"]) for s in (nurse_session, physician_session))
    patient, other = new_patient(nurse), new_patient(nurse)
    session = UUID(write(SHEETS, {"patientId": str(patient)}, nurse)["sessionId"])
    timestamp = datetime.now(timezone.utc).isoformat()
    history = CULTURES + f"?patientId={patient}"
    sample = {"patientId": str(patient), "specimen": "Synthetic descriptor", "collectedAt": timestamp,
              "laboratoryName": "Synthetic laboratory"}
    call(history, expected=401)
    call(history, token=nurse, expected=403)
    write(CULTURES, sample, nurse, 403)
    grant_fixture()
    write(CULTURES, sample, physician, 403)
    call(GATEWAY + f"/internal/treatment-sheets/{session}/laboratory-reference", token=nurse, expected=404)
    write(CULTURES, {**sample, "sessionId": str(uuid4())}, nurse, 422)
    write(CULTURES, {**sample, "patientId": str(other), "sessionId": str(session)}, nurse, 422)
    independent = write(CULTURES, sample, nurse)
    linked_sample, key = {**sample, "sessionId": str(session)}, uuid4()
    linked = write(CULTURES, linked_sample, nurse, key=key)
    check(independent.get("sessionId") is None and linked["sessionId"] == str(session)
          and linked["createdByUserId"] == str(nurse_id) and write(CULTURES, linked_sample, nurse, key=key) == linked,
          "Culture session ownership, actor or replay was inconsistent")
    write(CULTURES, sample, nurse, 409, key=key)
    culture = UUID(linked["cultureId"])
    reports = CULTURES + f"/{culture}/reports"
    independent_reports = CULTURES + "/" + independent["cultureId"] + "/reports"
    pending = {"reportStatus": "PENDING", "cultureResult": "UNKNOWN", "reportedAt": timestamp}
    write(independent_reports, pending, nurse)
    items = [{"antimicrobialName": "Synthetic label A", "interpretation": "S"},
             {"antimicrobialName": "Synthetic label B", "interpretation": "I"}]
    preliminary = {**pending, "reportStatus": "PRELIMINARY", "susceptibilities": items}
    write(reports, {**preliminary, "reportStatus": "CORRECTED"}, nurse, 400)
    write(reports, {**preliminary, "susceptibilities": [{**items[0], "interpretation": "EXTRA"}]}, nurse, 400)
    initial = write(reports, preliminary, nurse)
    original = UUID(initial["report"]["versionId"])
    check(initial["report"]["recordedByUserId"] == str(nurse_id)
          and [item["interpretation"] for item in initial["susceptibilities"]] == ["S", "I"]
          and all(item["reportVersionId"] == str(original) for item in initial["susceptibilities"]),
          "Original susceptibility attachments were incorrect")

    correction_url = reports + f"/{original}/corrections"
    final_report = {**pending, "reportStatus": "FINAL", "cultureResult": "NEGATIVE",
                    "susceptibilities": [{**items[0], "interpretation": "R"}]}
    correction = {"report": final_report, "correctionReason": "Synthetic correction"}
    write(correction_url, correction, nurse, 403)
    write(correction_url, {**correction, "correctionReason": ""}, physician, 400)
    write(independent_reports + f"/{original}/corrections", correction, physician, 404)
    lab("""
        ALTER TABLE outbox_event ADD CONSTRAINT ci_culture_audit_failure
        CHECK (event_type <> 'CULTURE_REPORT_CORRECTED') NOT VALID
        """)
    correction_key = uuid4()
    try:
        write(correction_url, correction, physician, 503, key=correction_key)
        check(call(reports, token=physician) == [initial["report"]]
              and call(reports + f"/{original}", token=physician) == initial, "Failed audit altered culture history")
    finally:
        lab("ALTER TABLE outbox_event DROP CONSTRAINT ci_culture_audit_failure")
    updated = write(correction_url, correction, physician, key=correction_key)
    revised = UUID(updated["report"]["versionId"])
    check(updated["report"]["recordedByUserId"] == str(physician_id) and updated["report"]["versionNumber"] == 2
          and updated["report"]["cultureResult"] == "NEGATIVE"
          and [item["interpretation"] for item in updated["susceptibilities"]] == ["R"]
          and updated["susceptibilities"][0]["reportVersionId"] == str(revised)
          and write(correction_url, correction, physician, key=correction_key) == updated,
          "Correction attribution, version attachment or replay changed")
    write(correction_url, correction, physician, 409)
    call(f"{PATIENTS}/{patient}/status", token=nurse, method="PATCH",
         body={"status": "TEMPORARILY_INACTIVE", "reason": "Synthetic culture history"})
    write(CULTURES, sample, nurse, 422)
    check(len(call(history, token=nurse)) == 2 and call(reports + f"/{original}", token=physician) == initial
          and call(reports + "?limit=1&offset=1", token=physician) == [initial["report"]]
          and initial["report"]["cultureResult"] == "UNKNOWN", "Inactive culture history was altered")
    assert_persistence(patient, culture, session, original, revised)
    print("Culture passed. Verified optional authenticated Treatment linkage, patient ownership, report versions, "
          "per-version susceptibility entries, grants and local Audit rollback.")


if __name__ == "__main__":
    main()
