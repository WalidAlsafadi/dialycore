"""Verify the synthetic prescription workflow and its Treatment integration."""

import os
import secrets
import subprocess
from time import monotonic, sleep
from urllib.error import URLError
from uuid import UUID, uuid4

from staff_demo import GATEWAY, IDENTITY, PATIENTS, ROOT, SHEETS, call, check, login


ORDERS = GATEWAY + "/api/prescriptions"


def new_patient(token):
    return UUID(call(PATIENTS, token=token, expected=201, body={
        "firstName": "Demo", "lastName": "Orders", "dateOfBirth": "1980-01-01", "gender": "UNKNOWN",
        "hospitalPatientNumber": f"DEMO-HOSP-{secrets.randbelow(1_000_000):06d}",
        "governmentId": f"DEMO-GOV-{secrets.randbelow(100_000_000):08d}",
    })["patientId"])


def sql(service, db, statement):
    return subprocess.check_output([
        "docker", "compose", "-f", str(ROOT / "compose.yml"), "-f", str(ROOT / "compose.staff.yml"),
        "-f", str(ROOT / "compose.orders.yml"), "-p", os.getenv("ORDERS_COMPOSE_PROJECT", "dialycore-orders"),
        "exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", db, "-d", db, "-Atc", statement,
    ], text=True).strip()


def verified_ready(nurse):
    deadline = monotonic() + 90
    while True:
        try:
            call(ORDERS + f"?patientId={UUID(int=0)}", token=nurse)
            return
        except (RuntimeError, URLError):
            if monotonic() >= deadline:
                raise
            sleep(2)


def verify_storage(first, second, session, physician, nurse):
    orders = sql("orders-db", "dialycore_orders", f"""
        SELECT
          (SELECT count(*) FROM prescription_version WHERE version_id IN ('{first}', '{second}')),
          (SELECT count(*) FROM prescription_acknowledgment
             WHERE version_id IN ('{first}', '{second}') AND nurse_user_id = '{nurse}'),
          (SELECT count(*) FROM outbox_event WHERE payload->>'entity_id' IN ('{first}', '{second}')),
          (SELECT count(*) FROM prescription_version WHERE version_id = '{first}' AND issued_by_user_id = '{physician}'),
          to_regclass('public.patients') IS NULL,
          to_regclass('public.dialysis_sessions') IS NULL
        """)
    check(orders == "2|2|8|1|t|t", f"Unexpected Orders persistence verification: {orders}")
    treatment = sql("treatment-db", "dialycore_treatment", f"""
        SELECT prescription_version_id, prescription_snapshot->>'dryWeightKg',
               to_regclass('public.prescription_version') IS NULL,
               NOT EXISTS (
                 SELECT 1 FROM pg_constraint c
                 JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
                 WHERE c.conrelid = 'dialysis_sessions'::regclass AND c.contype = 'f'
                    AND a.attname = 'prescription_version_id')
        FROM dialysis_sessions WHERE session_id = '{session}'
        """)
    check(treatment == f"{second}|71.5|t|t", "Treatment did not retain its independent prescription snapshot")


def verify_personal_acknowledgment(url, start):
    if os.environ.get("GITHUB_ACTIONS") != "true":
        return
    # A disposable test-only second nurse has the same role and a different staff UUID.
    sql("identity-db", "dialycore_identity", f"""
        WITH added AS (
            INSERT INTO staff_accounts (staff_id, username, password_hash, display_name)
            SELECT '{uuid4()}', 'demo-second-nurse', password_hash, 'Demo Second Nurse'
            FROM staff_accounts WHERE username = 'demo-nurse' ON CONFLICT (username) DO NOTHING
            RETURNING staff_id
        )
        INSERT INTO staff_account_roles (staff_id, role_code) SELECT staff_id, 'NURSE' FROM added
        """)
    second_nurse = call(IDENTITY + "/login", body={
        "username": "demo-second-nurse", "password": os.environ["DEMO_NURSE_PASSWORD"], "deviceLabel": "Orders CI",
    })["accessToken"]
    call(url, body=start, token=second_nurse, method="PUT", expected=422)


def main():
    nurse_session = login("NURSE")
    physician_session = login("PHYSICIAN")
    nurse, physician = nurse_session["accessToken"], physician_session["accessToken"]
    admin = login("ADMIN")["accessToken"]
    verified_ready(nurse)
    patient, other = new_patient(nurse), new_patient(nurse)
    draft = {"patientId": str(patient), "settings": {
        "dryWeightKg": 70.5, "orderedDurationHours": 4, "frequencyPerWeek": 3,
        "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400, "dialyzerType": "Synthetic fixture",
    }}
    call(ORDERS, body=draft, key=uuid4(), token=nurse, expected=403)
    call(ORDERS, body=draft, key=uuid4(), expected=401)
    call(ORDERS, body={**draft, "patientId": str(UUID(int=0))}, key=uuid4(), token=physician, expected=422)
    key = uuid4()
    first_draft = call(ORDERS, body=draft, key=key, token=physician, expected=201)
    first = UUID(first_draft["versionId"])
    check(first_draft["status"] == "DRAFT", "New version was not a draft")
    check(call(ORDERS, body=draft, key=key, token=physician, expected=201)["versionId"] == str(first),
          "Repeated draft key created a duplicate")
    call(ORDERS, body={**draft, "patientId": str(other)}, key=key, token=physician, expected=409)
    first_url = ORDERS + f"/{first}"
    call(first_url, token=nurse, expected=404)
    call(first_url, token=admin, expected=403)
    call(first_url + "/acknowledgments", body={}, token=nurse, expected=409)
    call(first_url + "/issue", body={}, token=nurse, expected=403)
    check(call(first_url + "/issue", body={}, token=physician)["status"] == "ISSUED", "Issue failed")
    call(first_url + "/issue", body={}, token=physician)
    call(first_url + "/acknowledgments", body={}, token=physician, expected=403)
    first_ack = call(first_url + "/acknowledgments", body={}, token=nurse)
    check(call(first_url + "/acknowledgments", body={}, token=nurse) == first_ack,
          "Nurse acknowledgment was duplicated")
    check(call(first_url, token=nurse)["status"] == "ISSUED", "Acknowledgment changed the global status")
    call(GATEWAY + f"/internal/prescriptions/{first}", token=nurse, expected=404)

    next_draft = {**draft, "prescriptionId": first_draft["prescriptionId"],
                  "settings": {**draft["settings"], "dryWeightKg": 71.5}}
    second = UUID(call(ORDERS, body=next_draft, key=uuid4(), token=physician, expected=201)["versionId"])
    second_url = ORDERS + f"/{second}"
    call(second_url + "/issue", body={}, token=physician)
    historical = call(first_url, token=nurse)
    check(historical["status"] == "SUPERSEDED" and historical["settings"]["dryWeightKg"] == 70.5,
          "Replacement did not preserve the issued history")

    key = uuid4()
    sheet = call(SHEETS, body={"patientId": str(patient)}, key=key, token=nurse, expected=201)
    session = UUID(sheet["sessionId"])
    check(call(SHEETS, body={"patientId": str(patient)}, key=key, token=nurse, expected=201)["sessionId"]
          == str(session), "Repeated treatment key created a duplicate")
    url = SHEETS + f"/{session}"
    start = {"revision": 0, "state": "IN_PROGRESS", "startedAt": "2026-07-08T08:15:00Z", "measurements": {}}
    for version in (None, str(first), str(second)):
        call(url, body={**start, "prescriptionVersionId": version}, token=nurse, method="PUT", expected=422)
    call(second_url + "/acknowledgments", body={}, token=nurse)
    verify_personal_acknowledgment(url, {**start, "prescriptionVersionId": str(second)})
    wrong_patient_sheet = UUID(call(SHEETS, body={"patientId": str(other)}, key=uuid4(),
                                    token=nurse, expected=201)["sessionId"])
    call(SHEETS + f"/{wrong_patient_sheet}", body={**start, "prescriptionVersionId": str(second)},
         token=nurse, method="PUT", expected=422)
    linked = call(url, body={**start, "prescriptionVersionId": str(second)}, token=nurse, method="PUT")
    check(linked["prescriptionVersionId"] == str(second) and linked["measurements"]["targetWeightKg"] == 71.5,
          "Treatment did not capture the verified dry weight")
    call(second_url + "/discontinue", body={}, token=physician)
    check(call(second_url, token=nurse)["status"] == "DISCONTINUED", "Discontinuation did not preserve history")
    check(call(url, token=nurse)["prescriptionSnapshot"]["dryWeightKg"] == 71.5,
          "Source discontinuation changed historical treatment")
    verify_storage(first, second, session, UUID(physician_session["staff"]["staffId"]),
                   UUID(nurse_session["staff"]["staffId"]))
    print("Orders demo passed. Verified version history, role boundaries, idempotency, personal acknowledgment, "
          "independent storage, and the Treatment prescription snapshot.")


if __name__ == "__main__":
    main()
