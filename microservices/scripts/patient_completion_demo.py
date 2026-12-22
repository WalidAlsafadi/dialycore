"""Verify Patient lifecycle and records with existing synthetic staff in disposable CI."""

import os
from datetime import date
from uuid import UUID, uuid4

from orders_demo import ORDERS, new_patient
from scheduling_demo import OCCURRENCES, ROOMS, SCHEDULES, book, sql, write
from staff_demo import GATEWAY, PATIENTS, SHEETS, TREATMENT, call, check, login


def grant_fixture_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE s.username = 'demo-nurse' AND p.permission_code IN
            ('patient.lifecycle.read', 'patient.lifecycle.write', 'patient.clinical.read', 'patient.clinical.write')
        ON CONFLICT DO NOTHING
        """)


def exercise_records(url, nurse, other):
    check(call(url + "/allergy-status", token=nurse)["allergyStatus"] == "UNKNOWN", "New allergy status was assumed")
    check(call(url + "/allergies", token=nurse) == [], "New patient already had allergy entries")
    call(url + "/allergy-status", token=nurse, method="PATCH", body={"status": "NO_KNOWN_ALLERGIES"})
    check(call(url + "/allergy-status", token=nurse)["allergyStatus"] == "NO_KNOWN_ALLERGIES",
          "Explicit negative allergy declaration was not retained")
    request = uuid4()
    allergy_input = {"substance": "Synthetic substance", "reaction": "Synthetic reaction",
                     "severity": "Synthetic documented severity"}
    allergy = write(url + "/allergies", allergy_input, nurse, key=request)
    check(write(url + "/allergies", allergy_input, nurse, key=request) == allergy, "Allergy retry created a duplicate")
    write(url + "/allergies", {**allergy_input, "reaction": "Different synthetic reaction"}, nurse, 409, key=request)
    call(url + "/allergy-status", token=nurse, method="PATCH", body={"status": "NO_KNOWN_ALLERGIES"}, expected=409)
    check(call(url + "/allergy-status", token=nurse)["allergyStatus"] == "KNOWN_ALLERGIES" and
          call(url + "/allergies", token=nurse) == [allergy], "A positive allergy was obscured")

    condition = write(url + "/medical-conditions", {"conditionName": "Synthetic condition", "status": "Documented",
                      "diagnosisDate": "2001-01-01", "notes": "Synthetic original note"}, nurse)
    call(PATIENTS + f"/{other}/medical-conditions/" + condition["id"], token=nurse, method="PATCH",
         body={"status": "Wrong patient"}, expected=404)
    amended = call(url + "/medical-conditions/" + condition["id"], token=nurse, method="PATCH",
                   body={"status": "Reviewed"})
    check(amended["status"] == "Reviewed" and amended["notes"] == condition["notes"] and
          amended["createdAt"] == condition["createdAt"], "Condition status update overwrote history")

    surgery = write(url + "/surgery-history", {"procedureName": "Synthetic procedure", "procedureDate": "2002-02-02",
                    "hospital": "Synthetic facility"}, nurse)
    check(call(url + "/surgery-history", token=nurse) == [surgery], "Surgery history was not retained")
    call(url + "/emergency-contact", token=nurse, expected=404)
    contact = {"contactName": "Synthetic Contact", "relationship": "Synthetic relationship", "phoneNumber": "+000 000"}
    original = write(url + "/emergency-contact", contact, nurse)
    write(url + "/emergency-contact", contact, nurse, 409)
    updated = call(url + "/emergency-contact", token=nurse, method="PUT", body={**contact, "phoneNumber": "+000 001"})
    check(updated["id"] == original["id"] and updated["createdAt"] == original["createdAt"] and
          call(url + "/emergency-contact", token=nurse) == updated, "Contact update did not preserve singleton identity")


def exercise_history(url, patient, actor, nurse, physician):
    def change(state, expected=200, **extra):
        return call(url + "/status", token=nurse, method="PATCH", expected=expected,
                    body={"status": state, "reason": "Synthetic lifecycle reason", **extra})

    check(call(url + "/status", token=nurse)["status"] == "ACTIVE", "New patient did not default to ACTIVE")
    call(url + "/status", token=physician, method="PATCH", body={"status": "TEMPORARILY_INACTIVE", "reason": "Denied"},
         expected=403)
    call(url + "/status", token=nurse, method="PATCH", body={"status": "TEMPORARILY_INACTIVE", "reason": " "}, expected=400)
    change("DIALYSIS_DISCONTINUED", 422)

    # An induced local audit failure must roll the mutation and its history back together.
    sql("patient-db", "dialycore_patient", """
        ALTER TABLE outbox_event ADD CONSTRAINT ci_force_lifecycle_audit_failure
        CHECK (event_type <> 'PATIENT_STATUS_CHANGED') NOT VALID
        """)
    try:
        change("TEMPORARILY_INACTIVE", 500)
        check(call(url + "/status", token=nurse)["status"] == "ACTIVE" and
              call(url + "/status-history", token=nurse) == [], "Audit failure left a partial lifecycle write")
    finally:
        sql("patient-db", "dialycore_patient", "ALTER TABLE outbox_event DROP CONSTRAINT ci_force_lifecycle_audit_failure")

    first = change("TEMPORARILY_INACTIVE")
    check(first["changedByUserId"] == str(actor) and first["previousStatus"] == "ACTIVE", "Staff attribution is incorrect")
    change("ACTIVE", 409)
    change("TRANSFERRED")
    transplant = change("DIALYSIS_DISCONTINUED", discontinuationReason="KIDNEY_TRANSPLANTATION")
    check(transplant["discontinuationReason"] == "KIDNEY_TRANSPLANTATION", "Transplantation category was lost")
    change("DECEASED")
    change("TRANSFERRED", 409)
    history = call(url + "/status-history", token=nurse)
    check([entry["newStatus"] for entry in history] ==
          ["DECEASED", "DIALYSIS_DISCONTINUED", "TRANSFERRED", "TEMPORARILY_INACTIVE"], "Status history is incomplete")
    sql("patient-db", "dialycore_patient", f"""
        DO $$
        BEGIN
            BEGIN
                UPDATE patient_status_history SET reason = 'tampered' WHERE patient_id = '{patient}';
                RAISE EXCEPTION 'Status history was mutable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
            BEGIN
                DELETE FROM patient_status_history WHERE id = '{UUID(first["id"])}';
                RAISE EXCEPTION 'Status history was deletable';
            EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
            END;
        END $$;
        """)
    check(call(url + "/status-history", token=nurse) == history, "Status history was changed")


def verify_audit(patient, actor):
    result = sql("patient-db", "dialycore_patient", f"""
        SELECT
          (SELECT count(*) FROM patient_status_history WHERE patient_id = '{patient}'),
          (SELECT count(*) FROM outbox_event WHERE event_type = 'PATIENT_STATUS_CHANGED'
             AND payload->>'patient_id' = '{patient}' AND payload->>'actor_user_id' = '{actor}' AND published_at IS NULL),
          (SELECT count(*) FROM outbox_event WHERE event_type IN
             ('PATIENT_REGISTERED','MEDICAL_CONDITION_RECORDED','MEDICAL_CONDITION_UPDATED','ALLERGY_RECORDED',
              'ALLERGY_STATUS_DECLARED','SURGERY_RECORDED','EMERGENCY_CONTACT_RECORDED','EMERGENCY_CONTACT_UPDATED')
             AND payload->>'patient_id' = '{patient}' AND payload->>'actor_user_id' = '{actor}'),
          (SELECT count(*) FROM outbox_event WHERE event_type IN
             ('PATIENT_STATUS_HISTORY_READ','MEDICAL_CONDITIONS_READ','ALLERGIES_READ','SURGERY_HISTORY_READ',
              'ALLERGY_STATUS_READ','EMERGENCY_CONTACT_READ') AND payload->>'patient_id' = '{patient}'),
          (SELECT created_by_user_id = '{actor}' AND updated_by_user_id = '{actor}' FROM patients WHERE patient_id = '{patient}'),
          NOT EXISTS (SELECT 1 FROM outbox_event WHERE payload->>'patient_id' = '{patient}'
              AND payload::text ~ 'Synthetic|DEMO-GOV|DEMO-HOSP|[+]000')
        """)
    status_rows, audit_rows, actions, read_audit, attributed, redacted = result.split("|")
    check((status_rows, audit_rows, actions) == ("4", "4", "8") and int(read_audit) >= 6
          and attributed == "t" and redacted == "t", "Patient audit or attributed persistence is inconsistent")


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("Patient completion fixtures require disposable CI databases.")
    nurse_session = login("NURSE")
    nurse = nurse_session["accessToken"]
    actor = UUID(nurse_session["staff"]["staffId"])
    physician, admin = (login(role)["accessToken"] for role in ("PHYSICIAN", "ADMIN"))
    patient, other = new_patient(nurse), new_patient(nurse)
    url = PATIENTS + f"/{patient}"
    call(url + "/status", expected=401)
    call(url + "/status", token=admin, expected=403)
    call(url + "/status", token=nurse, expected=403)
    call(url + "/allergies", token=nurse, expected=403)
    call(url + "/status", token=nurse, method="PATCH",
         body={"status": "TEMPORARILY_INACTIVE", "reason": "Denied"}, expected=403)
    grant_fixture_permissions()
    call(url + "/status", token=admin, expected=403)
    call(url + "/allergies", token=physician, expected=403)

    body = {"patientId": str(patient)}
    room = UUID(write(ROOMS, {"roomName": f"Demo lifecycle {uuid4()}", "machineCapacity": 1}, nurse)["roomId"])
    date_today = date.today()
    booking = book(room, patient, date_today, "LIFECYCLE-FIXTURE")
    occurrence = write(OCCURRENCES, booking, nurse)
    sheet = write(SHEETS, body, nurse)
    prescription = write(ORDERS, {**body, "settings": {"dryWeightKg": 70, "orderedDurationHours": 4,
                         "frequencyPerWeek": 3, "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400,
                         "dialyzerType": "Synthetic fixture"}}, physician)
    rx = ORDERS + "/" + prescription["versionId"]
    write(rx + "/issue", {}, physician, 200)
    write(rx + "/acknowledgments", {}, nurse, 200)

    exercise_records(url, nurse, other)
    exercise_history(url, patient, actor, nurse, physician)
    call(GATEWAY + f"/internal/patients/{patient}", token=nurse, expected=404)
    write(SHEETS, body, nurse, 422)
    write(TREATMENT, {**body, "kind": "PLANNED", "plannedStartAt": "2026-12-22T08:00:00Z"}, nurse, 422)
    write(SHEETS + "/" + sheet["sessionId"], {"revision": 0, "state": "IN_PROGRESS",
          "startedAt": "2026-12-22T08:00:00Z", "measurements": {}, "prescriptionVersionId": prescription["versionId"]},
          nurse, 422, method="PUT")
    write(OCCURRENCES, {**booking, "period": "LIFECYCLE-SECOND"}, nurse, 422)
    write(SCHEDULES, {**body, "effectiveFrom": date_today.isoformat(), "slots": [{"roomId": str(room),
          "dayOfWeek": 1, "period": "LIFECYCLE-FIXTURE", "plannedDurationHours": 4}]}, nurse, 422)
    check(call(url, token=physician)["patientId"] == str(patient), "Historical patient is no longer readable")
    check(call(SHEETS + "/" + sheet["sessionId"], token=nurse) == sheet and
          call(OCCURRENCES + "/" + occurrence["occurrenceId"], token=nurse) == occurrence and
          call(rx, token=nurse)["status"] == "ISSUED", "Lifecycle modified a historical clinical record or future booking")
    check(len(call(url + "/medical-conditions", token=nurse)) == 1, "Historical clinical record disappeared")
    verify_audit(patient, actor)
    print("Patient completion passed. Verified eligibility, authorization, append-only history, clinical records, "
          "allergy knowledge, historical access, and transactional audit rollback.")


if __name__ == "__main__":
    main()
