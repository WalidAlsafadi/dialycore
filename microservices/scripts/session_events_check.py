"""Verify session complications and interventions against disposable CI services."""

import os
from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

from orders_demo import new_patient
from scheduling_demo import sql, write
from staff_demo import PATIENTS, SHEETS, TREATMENT, call, check, login
from vascular_access_demo import prepare_prescription


def grant_fixture_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE (s.username = 'demo-nurse' AND p.permission_code = 'treatment.session-events.record')
           OR (s.username IN ('demo-nurse', 'demo-physician') AND p.permission_code = 'treatment.session-events.read')
        ON CONFLICT DO NOTHING
        """)


def verify_atomicity(session, url, command, nurse, before, entries):
    sql("treatment-db", "dialycore_treatment", """
        ALTER TABLE treatment_audit_outbox ADD CONSTRAINT ci_force_session_event_audit_failure
        CHECK (action NOT IN ('SESSION_INTERVENTION_RECORDED', 'SESSION_INTERVENTIONS_READ')) NOT VALID
        """)
    key = uuid4()
    try:
        write(url + "/interventions", command, nurse, 503, key=key)
        call(url + "/interventions", token=nurse, expected=503)
        check(call(url, token=nurse) == before, "Audit failure left a partial sheet revision")
        saved = sql("treatment-db", "dialycore_treatment", f"""
            SELECT count(*) FROM session_intervention WHERE session_id = '{session}' AND request_key = '{key}'
            """)
        check(saved == "0", "Audit failure left an intervention or reserved retry key")
    finally:
        sql("treatment-db", "dialycore_treatment",
            "ALTER TABLE treatment_audit_outbox DROP CONSTRAINT ci_force_session_event_audit_failure")
    check(call(url + "/interventions", token=nurse) == entries, "Audit failure changed intervention history")
    return write(url + "/interventions", command, nurse, key=key)


def verify_database(session, other, complication, linked, actor):
    sql("treatment-db", "dialycore_treatment", f"""
        DO $$
        BEGIN
            BEGIN
                INSERT INTO session_intervention (intervention_id, session_id, complication_id, intervention_type,
                    description, performed_at, performed_by_user_id, request_key)
                VALUES (gen_random_uuid(), '{other}', '{complication}', 'Synthetic SQL fixture', 'Synthetic fixture',
                    CURRENT_TIMESTAMP, '{actor}', gen_random_uuid());
                RAISE EXCEPTION 'Cross-session intervention was accepted by PostgreSQL';
            EXCEPTION WHEN foreign_key_violation THEN NULL;
            END;
        END $$;
        """)
    evidence = sql("treatment-db", "dialycore_treatment", f"""
        SELECT count(*) FILTER (WHERE action = 'SESSION_COMPLICATION_RECORDED' AND actor_id = '{actor}'),
               count(*) FILTER (WHERE action = 'SESSION_INTERVENTION_RECORDED' AND actor_id = '{actor}'),
               count(*) FILTER (WHERE action = 'SESSION_INTERVENTIONS_READ') >= 2,
               count(*) FILTER (WHERE action = 'SESSION_INTERVENTION_RECORDED' AND session_intervention_id = '{linked}'),
               count(*) FILTER (WHERE action = 'SHEET_SIGNED')
        FROM treatment_audit_outbox WHERE session_id = '{session}';
        """)
    check(evidence == "3|2|t|1|1", f"Unexpected session audit evidence ({evidence})")


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("Session event fixtures require disposable CI databases.")
    staff = login("NURSE")
    nurse, actor = staff["accessToken"], UUID(staff["staff"]["staffId"])
    physician = login("PHYSICIAN")["accessToken"]
    admin = login("ADMIN")["accessToken"]
    patient = new_patient(nurse)
    version = prepare_prescription(patient, nurse, physician)
    draft = write(SHEETS, {"patientId": str(patient)}, nurse)
    other = UUID(write(SHEETS, {"patientId": str(patient)}, nurse)["sessionId"])
    session = UUID(draft["sessionId"])
    url = f"{SHEETS}/{session}"
    complications, interventions = url + "/complications", url + "/interventions"
    now = datetime.now(timezone.utc).replace(microsecond=0) - timedelta(hours=5)
    start = {"revision": 0, "state": "IN_PROGRESS", "startedAt": now.isoformat(), "measurements": {},
             "prescriptionVersionId": version}
    complication = {"complicationType": "Synthetic observation", "severity": "Synthetic recorded severity",
                    "occurredAt": (now + timedelta(minutes=30)).isoformat()}
    intervention = {"interventionType": "Synthetic intervention", "description": "Synthetic description",
                    "performedAt": (now + timedelta(minutes=45)).isoformat()}

    call(complications, expected=401)
    call(complications, token=nurse, expected=403)
    write(complications, complication, nurse, 403)
    grant_fixture_permissions()
    call(complications, token=admin, expected=403)
    write(complications, complication, physician, 403)
    write(complications, complication, nurse, 409)
    write(f"{SHEETS}/{uuid4()}/complications", complication, nurse, 404)
    planned = write(TREATMENT, {"patientId": str(patient), "kind": "PLANNED", "plannedStartAt": now.isoformat()}, nurse)
    write(f"{SHEETS}/{planned['sessionId']}/complications", complication, nurse, 404)
    call(url, token=nurse, method="PUT", body=start)
    other_url = f"{SHEETS}/{other}"
    call(other_url, token=nurse, method="PUT", body=start)

    key = uuid4()
    first = write(complications, complication, nurse, key=key)
    check(first["recordedByUserId"] == str(actor) and first.get("outcome") is None, "Complication attribution or outcome changed")
    check(write(complications, complication, nurse, key=key) == first, "Complication replay created another entry")
    write(complications, {**complication, "severity": "Different synthetic description"}, nurse, 409, key=key)
    second = write(complications, {**complication, "outcome": "Synthetic observed outcome"}, nurse)
    first_id = UUID(first["complicationId"])
    linked_input = {**intervention, "complicationId": str(first_id), "patientResponse": "Synthetic response"}
    write(other_url + "/interventions", linked_input, nurse, 422)
    write(interventions, {**linked_input, "complicationId": str(uuid4())}, nurse, 422)
    call(other_url + f"/complications/{first_id}", token=physician, expected=404)
    linked = write(interventions, linked_input, nurse)
    check(linked["complicationId"] == str(first_id) and linked["performedByUserId"] == str(actor),
          "Intervention link or actor did not persist")
    before = call(url, token=nurse)
    unlinked = verify_atomicity(session, url, intervention, nurse, before, [linked])
    check(unlinked.get("complicationId") is None and unlinked.get("patientResponse") is None,
          "An unrelated complication or response was inferred")

    completed = call(url, token=nurse, method="PUT", body={
        "revision": call(url, token=nurse)["revision"], "state": "COMPLETED", "startedAt": start["startedAt"],
        "endedAt": (now + timedelta(hours=4)).isoformat(), "measurements": {}})
    third = write(complications, {**complication, "outcome": "Synthetic pre-sign outcome"}, nurse)
    write(url + "/sign", {"revision": completed["revision"]}, nurse, 409)
    signed = write(url + "/sign", {"revision": completed["revision"] + 1}, nurse, 200)
    write(complications, complication, nurse, 409)
    write(interventions, intervention, nurse, 409)
    check(call(url, token=physician) == signed, "Rejected events modified the signed treatment sheet")

    call(f"{PATIENTS}/{patient}/status", token=nurse, method="PATCH",
         body={"status": "TEMPORARILY_INACTIVE", "reason": "Synthetic history fixture"})
    history = call(complications, token=physician)
    check({item["complicationId"] for item in history} == {item["complicationId"] for item in (first, second, third)},
          "Complication history was lost")
    check(call(complications + "?limit=1&offset=1", token=physician) == history[1:2], "History pagination is inconsistent")
    check(call(complications + f"/{first_id}", token=physician) == first, "Complication detail changed")
    entries = call(interventions, token=physician)
    linked_id = UUID(linked["interventionId"])
    check({item["interventionId"] for item in entries} == {item["interventionId"] for item in (linked, unlinked)}
          and call(interventions + f"/{linked_id}", token=physician) == linked, "Intervention history changed")
    verify_database(session, other, first_id, linked_id, actor)
    print("Session events passed. Verified permissions, actor attribution, same-session integrity, audit rollback, "
          "and immutable signed history.")


if __name__ == "__main__":
    main()
