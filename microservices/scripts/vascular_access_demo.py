"""Verify Treatment-owned vascular access on disposable Linux CI services."""

import json
import os
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from threading import Barrier
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4

from orders_demo import ORDERS, new_patient
from scheduling_demo import sql, write
from staff_demo import GATEWAY, PATIENTS, SHEETS, call, check, login

ACCESSES = GATEWAY + "/api/vascular-accesses"
ESTABLISHED = "2020-01-01"
SESSION_DATE = datetime.now(timezone.utc).date().isoformat()
ENDED = {"endedDate": SESSION_DATE}


def grant_fixture_permissions():
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT s.staff_id, p.permission_code, true FROM staff_accounts s CROSS JOIN permissions p
        WHERE s.username = 'demo-nurse' AND p.permission_code LIKE 'treatment.access.%'
        ON CONFLICT DO NOTHING
        """)


def concurrent_requests(commands, token):
    barrier = Barrier(len(commands), timeout=10)

    def request(command):
        url, method, body = command
        req = Request(url, json.dumps(body).encode() if body is not None else None, {
            "Authorization": "Bearer " + token, "Content-Type": "application/json",
            "Idempotency-Key": str(uuid4()),
        }, method=method)
        barrier.wait()
        try:
            reply = urlopen(req, timeout=20)
        except HTTPError as error:
            reply = error
        with reply:
            return reply.status

    with ThreadPoolExecutor(max_workers=len(commands)) as pool:
        return sorted(pool.map(request, commands))


def prepare_accesses(patient, nurse, physician, actor):
    query = f"?patientId={patient}"
    listing = ACCESSES + query
    primary = ACCESSES + "/primary" + query
    entry = {"patientId": str(patient), "accessType": "Synthetic access", "site": "Synthetic site",
             "side": "Synthetic side", "establishedDate": ESTABLISHED}
    call(listing, expected=401)
    call(listing, token=nurse, expected=403)
    write(ACCESSES, entry, nurse, 403)
    write(SHEETS, {"patientId": str(patient), "vascularAccessId": str(uuid4())}, nurse, 403)
    grant_fixture_permissions()
    call(primary, token=nurse, expected=404)
    check(concurrent_requests([(ACCESSES, "POST", {**entry, "isPrimary": True})] * 2, nurse) == [201, 409],
          "Concurrent registration permitted two current primary accesses")
    first = call(primary, token=nurse)
    check(first["isPrimary"] and first["approvedByUserId"] == str(actor)
          and first["createdByUserId"] == str(actor), "Primary or authenticated registration attribution is incorrect")
    key = uuid4()
    second = write(ACCESSES, entry, nurse, key=key)
    check(write(ACCESSES, entry, nurse, key=key) == second, "Registration replay created a duplicate")
    write(ACCESSES, {**entry, "side": "Different synthetic side"}, nurse, 409, key=key)
    third = write(ACCESSES, {**entry, "site": "Second synthetic site"}, nurse)
    urls = [ACCESSES + "/" + access["accessId"] for access in (first, second, third)]
    call(urls[0], token=physician, expected=403)
    call(urls[0] + "/end", token=physician, method="PUT", body=ENDED, expected=403)
    check(concurrent_requests([(url + "/primary", "PUT", None) for url in urls[1:]], nurse) == [200, 200],
          "Concurrent primary selections failed")
    entries = call(listing, token=nurse)
    check(len(entries) == 3 and sum(a["isPrimary"] for a in entries) == 1
          and all(a.get("endedDate") is None for a in entries), "Primary selection did not preserve the other records")
    sql("treatment-db", "dialycore_treatment", f"""
        DO $$
        DECLARE rejected_constraint text;
        BEGIN
            BEGIN
                UPDATE vascular_access SET is_primary = true
                WHERE access_id = '{UUID(first["accessId"])}';
                RAISE EXCEPTION 'Missing database protection for current primary';
            EXCEPTION WHEN unique_violation THEN
                GET STACKED DIAGNOSTICS rejected_constraint = CONSTRAINT_NAME;
                IF rejected_constraint <> 'vascular_access_one_current_primary' THEN RAISE; END IF;
            END;
        END $$;
        """)
    return urls, first, second


def prepare_prescription(patient, nurse, physician):
    version = write(ORDERS, {"patientId": str(patient), "settings": {"dryWeightKg": 70, "orderedDurationHours": 4,
                    "frequencyPerWeek": 3, "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400,
                    "dialyzerType": "Synthetic fixture"}}, physician)["versionId"]
    write(ORDERS + "/" + version + "/issue", {}, physician, 200)
    write(ORDERS + "/" + version + "/acknowledgments", {}, nurse, 200)
    return version


def exercise_sheets(patient, other, nurse, physician, urls, first, second):
    version = prepare_prescription(patient, nurse, physician)
    body = {"patientId": str(patient), "vascularAccessId": first["accessId"]}
    write(SHEETS, {**body, "patientId": str(other)}, nurse, 422)
    linked = write(SHEETS, body, nurse)
    linked_url = SHEETS + "/" + linked["sessionId"]
    check(linked["vascularAccessId"] == first["accessId"] and "vascularAccessSnapshot" not in linked,
          "Draft reference or snapshot timing is incorrect")
    unlinked = write(SHEETS, {"patientId": str(patient)}, nurse)
    check("vascularAccessId" not in unlinked and "vascularAccessSnapshot" not in unlinked,
          "A treatment without an access reference acquired a primary automatically")
    draft = write(SHEETS, {**body, "vascularAccessId": second["accessId"]}, nurse)
    draft_url = SHEETS + "/" + draft["sessionId"]
    call(urls[1] + "/end", token=nurse, method="PUT", body=ENDED)
    write(SHEETS, {**body, "vascularAccessId": second["accessId"]}, nurse, 422)
    call(urls[1] + "/primary", token=nurse, method="PUT", expected=422)

    measurements = {"accessSite": "Synthetic actual observation"}
    start = {"state": "IN_PROGRESS", "revision": 0, "startedAt": SESSION_DATE + "T08:00:00Z",
             "prescriptionVersionId": version, "measurements": measurements}
    call(draft_url, token=nurse, method="PUT", body=start, expected=422)
    check(call(draft_url, token=nurse) == draft, "Failed start changed the draft")
    working = call(linked_url, token=nurse, method="PUT", body=start)
    snapshot = working["vascularAccessSnapshot"]
    check(snapshot["site"] == first["site"] and snapshot["accessType"] == first["accessType"],
          "Start failed to snapshot the actual access selection")

    sql("treatment-db", "dialycore_treatment", """
        ALTER TABLE treatment_audit_outbox ADD CONSTRAINT ci_force_vascular_audit_failure
        CHECK (action <> 'VASCULAR_ACCESS_ENDED') NOT VALID
        """)
    try:
        call(urls[0] + "/end", token=nurse, method="PUT", body=ENDED, expected=503)
        check(call(urls[0], token=nurse).get("endedDate") is None, "Audit failure left a partial end mutation")
    finally:
        sql("treatment-db", "dialycore_treatment",
            "ALTER TABLE treatment_audit_outbox DROP CONSTRAINT ci_force_vascular_audit_failure")
    ended = call(urls[0] + "/end", token=nurse, method="PUT", body=ENDED)
    check(call(urls[0] + "/end", token=nurse, method="PUT", body=ENDED) == ended, "End replay mutated history")
    call(urls[2] + "/primary", token=nurse, method="PUT")
    completed = {"state": "COMPLETED", "revision": working["revision"], "startedAt": start["startedAt"],
                 "endedAt": SESSION_DATE + "T12:00:00Z", "measurements": measurements}
    call(linked_url, token=nurse, method="PUT", body={**completed, "vascularAccessId": second["accessId"]},
         expected=409)
    done = call(linked_url, token=nurse, method="PUT", body=completed)
    signed = write(linked_url + "/sign", {"revision": done["revision"]}, nurse, 200)
    call(linked_url, token=nurse, method="PUT", body={**completed, "revision": signed["revision"],
         "measurements": {"accessSite": "Attempted overwrite"}}, expected=409)
    check(signed["vascularAccessId"] == first["accessId"] and signed["vascularAccessSnapshot"] == snapshot and
          signed["measurements"]["accessSite"] == measurements["accessSite"], "Historical access or observation changed")
    return linked_url, signed


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("Vascular access fixtures require disposable CI databases.")
    nurse_session = login("NURSE")
    nurse, actor = nurse_session["accessToken"], UUID(nurse_session["staff"]["staffId"])
    physician = login("PHYSICIAN")["accessToken"]
    patient, other = new_patient(nurse), new_patient(nurse)
    urls, first, second = prepare_accesses(patient, nurse, physician, actor)
    linked_url, signed = exercise_sheets(patient, other, nurse, physician, urls, first, second)
    call(PATIENTS + f"/{patient}/status", token=nurse, method="PATCH", body={
        "status": "TEMPORARILY_INACTIVE", "reason": "Synthetic history fixture"})
    write(ACCESSES, {"patientId": str(patient), "accessType": first["accessType"], "site": first["site"],
                     "side": first["side"], "establishedDate": ESTABLISHED}, nurse, 422)
    call(urls[2] + "/primary", token=nurse, method="PUT", expected=422)
    history = call(ACCESSES + f"?patientId={patient}", token=nurse)
    check(len(history) == 3 and sum(a.get("endedDate") is not None for a in history) == 2
          and call(urls[0], token=nurse)["endedDate"] == ENDED["endedDate"]
          and call(linked_url, token=physician) == signed, "Inactive patient history changed or became inaccessible")
    session = UUID(signed["sessionId"])
    evidence = sql("treatment-db", "dialycore_treatment", f"""
        SELECT
            count(*) FILTER (WHERE action = 'VASCULAR_ACCESS_REGISTERED'),
            count(*) FILTER (WHERE action = 'VASCULAR_ACCESS_ENDED'),
            count(*) FILTER (WHERE action = 'VASCULAR_ACCESS_PRIMARY_SELECTED') >= 2,
            count(*) FILTER (WHERE action = 'VASCULAR_ACCESS_PRIMARY_CLEARED') >= 2,
            bool_and(actor_id = '{actor}' AND request_id IS NOT NULL),
            (SELECT count(*) FROM treatment_audit_outbox
             WHERE session_id = '{session}' AND action = 'SHEET_SIGNED' AND actor_id = '{actor}')
        FROM treatment_audit_outbox WHERE vascular_patient_id = '{patient}';
        """)
    check(evidence == "3|2|t|t|t|1", f"Vascular or treatment audit evidence is inconsistent ({evidence})")
    print("Vascular access passed. Verified authorization, concurrent primary selection, database uniqueness, "
          "eligibility and start revalidation, signed history, and transactional audit rollback.")


if __name__ == "__main__":
    main()
