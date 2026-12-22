"""Verify the optional synthetic staff stack through Gateway and its owned database."""

import json
import os
from pathlib import Path
import secrets
import subprocess
from time import monotonic, sleep
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID

from demo import GATEWAY, check


ROOT = Path(__file__).resolve().parents[1]
IDENTITY = GATEWAY + "/api/identity"
PATIENTS = GATEWAY + "/api/patients"
TREATMENT = GATEWAY + "/api/dialysis-sessions"
SHEETS = GATEWAY + "/api/treatment-sheets"


def call(url, *, body=None, token=None, expected=200, method=None, key=None):
    headers = {"Accept": "application/json"}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = str(key)
    try:
        response = urlopen(Request(url, data, headers, method=method), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        check(response.status == expected, f"{url} returned {response.status}, expected {expected}")
        raw = response.read()
        return json.loads(raw) if raw else None


def login(role):
    return call(IDENTITY + "/login", body={
        "username": "demo-" + role.lower(), "deviceLabel": "Academic check",
        "password": os.environ[f"DEMO_{role}_PASSWORD"],
    })


def compose(*args):
    return subprocess.check_output([
        "docker", "compose", "-f", str(ROOT / "compose.yml"), "-f", str(ROOT / "compose.staff.yml"),
        "-p", "dialycore-staff", *args,
    ], text=True).strip()


def verify_storage(staff_id, session_id):
    result = compose(
        "exec", "-T", "identity-db", "psql", "-X", "-U", "dialycore_identity",
        "-d", "dialycore_identity", "-v", "ON_ERROR_STOP=1", "-Atc", f"""
        SELECT current_database(),
               EXISTS (SELECT 1 FROM device_sessions WHERE session_id = '{session_id}'
                         AND staff_id = '{staff_id}' AND revoked_at IS NOT NULL
                         AND refresh_digest ~ '^[[:xdigit:]]{{64}}$'),
               EXISTS (SELECT 1 FROM identity_audit_outbox WHERE entity_id = '{session_id}' AND action = 'SESSION_REVOKED'),
               EXISTS (SELECT 1 FROM identity_audit_outbox WHERE action = 'LOGIN' AND outcome = 'DENIED'),
               to_regclass('public.patients') IS NULL,
               to_regclass('public.dialysis_sessions') IS NULL
        """,
    )
    check(result == "dialycore_identity|t|t|t|t|t", "Identity database ownership or local audit check failed")


def verify_sheet(patient_id, nurse, physician):
    nurse_token = nurse["accessToken"]
    physician_token = physician["accessToken"]
    draft = call(SHEETS, token=nurse_token, body={"patientId": patient_id}, expected=201)
    sheet_id = UUID(draft["sessionId"])
    url = SHEETS + f"/{sheet_id}"
    call(url + "/sign", body={"revision": 0}, token=nurse_token, expected=409)
    started = "2026-07-08T08:15:00Z"
    ended = "2026-07-08T12:15:00Z"
    measurements = {"weightBeforeKg": 74.5, "weightAfterKg": 72.2, "bpBeforeSys": 124, "notes": "Synthetic session"}
    working = {"state": "IN_PROGRESS", "revision": 0, "startedAt": started, "measurements": measurements}
    call(url, body=working, token=nurse_token, method="PUT")
    call(url, body=working, token=nurse_token, method="PUT", expected=409)
    completed = {**working, "state": "COMPLETED", "revision": 1, "endedAt": ended}
    call(url, body=completed, token=nurse_token, method="PUT")
    call(url + "/sign", body={"revision": 2}, token=physician_token, expected=403)
    signed = call(url + "/sign", body={"revision": 2}, token=nurse_token)
    nurse_id = UUID(nurse["staff"]["staffId"])
    check(signed["signedBy"] == str(nurse_id) and signed["signerName"] == nurse["staff"]["displayName"],
          "Treatment sheet did not store verified nurse attribution")
    call(url + "/sign", body={"revision": 3}, token=nurse_token, expected=409)
    change = {**completed, "revision": 3, "measurements": {"notes": "Attempted overwrite"}}
    call(url, body=change, token=nurse_token, method="PUT", expected=409)
    read = call(url, token=physician_token)
    check(read == signed and read["measurements"]["notes"] == measurements["notes"], "Signed sheet changed")
    result = compose(
        "exec", "-T", "treatment-db", "psql", "-X", "-U", "dialycore_treatment",
        "-d", "dialycore_treatment", "-v", "ON_ERROR_STOP=1", "-Atc", f"""
        SELECT count(*), count(*) FILTER (WHERE action = 'SHEET_SIGNED' AND actor_id = '{nurse_id}')
        FROM treatment_audit_outbox WHERE session_id = '{sheet_id}'
        """,
    )
    check(result == "4|1", "Expected one audit event for each successful sheet action and none for denied actions")
    print("Clinical sheet verified. Nurse attribution, optimistic locking, and transactional audit passed.")


def main():
    deadline = monotonic() + 90
    while True:
        try:
            nurse = login("NURSE")
            break
        except RuntimeError:
            if monotonic() >= deadline:
                raise
            sleep(2)

    call(IDENTITY + "/login", body={
        "username": "demo-nurse", "password": secrets.token_urlsafe(24), "deviceLabel": "Rejected device",
    }, expected=401)
    admin = login("ADMIN")
    physician = login("PHYSICIAN")
    check("orders.issue" in physician["staff"]["permissions"], "Physician is missing orders.issue")
    check("orders.issue" not in nurse["staff"]["permissions"], "Nurse received orders.issue")
    check(admin["staff"]["permissions"] == ["identity.staff.manage"], "Administrator received clinical privileges")
    call(PATIENTS, expected=401)
    call(PATIENTS, token="invalid", expected=401)
    call(PATIENTS, token=admin["accessToken"], expected=403)
    call(PATIENTS, token=physician["accessToken"], body={}, expected=403)

    for service, port, path in [
            ("patient-service", 8081, "/api/patients"),
            ("treatment-service", 8082, "/api/dialysis-sessions?patientId=" + str(UUID(int=0)))]:
        status = compose("exec", "-T", service, "curl", "-s", "-o", "/dev/null", "-w", "%{http_code}",
                         f"http://127.0.0.1:{port}{path}")
        check(status == "401", f"{service} did not enforce authentication on the direct port")

    details = {
        "firstName": "Demo", "lastName": "Staffverification", "dateOfBirth": "1980-04-07", "gender": "UNKNOWN",
        "hospitalPatientNumber": f"DEMO-HOSP-{secrets.randbelow(1_000_000):06d}",
        "governmentId": f"DEMO-GOV-{secrets.randbelow(100_000_000):08d}",
    }
    patient = call(PATIENTS, body=details, token=nurse["accessToken"], expected=201)
    call(PATIENTS + "/" + patient["patientId"], token=physician["accessToken"])
    call(TREATMENT, token=nurse["accessToken"], body={
        "patientId": patient["patientId"], "kind": "PERFORMED",
        "startedAt": "2026-07-08T08:15:00Z", "endedAt": "2026-07-08T12:15:00Z",
    }, expected=201)
    verify_sheet(patient["patientId"], nurse, physician)

    staff_id = UUID(nurse["staff"]["staffId"])
    session_id = UUID(nurse["staff"]["sessionId"])
    refreshed = call(IDENTITY + "/refresh", body={"refreshToken": nurse["refreshToken"]})
    check(refreshed["refreshToken"] != nurse["refreshToken"], "Refresh token did not rotate")
    call(IDENTITY + "/refresh", body={"refreshToken": nurse["refreshToken"]}, expected=401)
    session_path = IDENTITY + f"/sessions/{session_id}/revoke"
    call(session_path, body={}, token=admin["accessToken"], expected=404)
    call(session_path, body={}, token=refreshed["accessToken"], expected=204)
    call(IDENTITY + "/me", token=refreshed["accessToken"], expected=401)
    call(PATIENTS, token=refreshed["accessToken"], expected=401)
    call(IDENTITY + "/refresh", body={"refreshToken": refreshed["refreshToken"]}, expected=401)
    call(IDENTITY + "/me", token=physician["accessToken"])
    verify_storage(staff_id, session_id)
    print("Staff demo passed. Verified Gateway and service authorization, clinical REST, rotation, revocation, and local audit persistence.")


if __name__ == "__main__":
    main()
