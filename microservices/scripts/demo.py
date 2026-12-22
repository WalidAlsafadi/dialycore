"""Exercise the local synthetic DialyCore stack. Requires only Python 3.10+ and, for SQL checks, Docker Compose."""

import argparse
import json
from pathlib import Path
import secrets
import subprocess
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import UUID


ROOT = Path(__file__).resolve().parents[1]
GATEWAY = "http://127.0.0.1:8088"
CONFIG = "http://127.0.0.1:8888"
EUREKA = "http://127.0.0.1:8761"


def request(url, *, method="GET", payload=None, expected=200):
    body = json.dumps(payload).encode() if payload is not None else None
    req = Request(url, body, {"Accept": "application/json", "Content-Type": "application/json"}, method=method)
    try:
        response = urlopen(req, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read()
        check(response.status == expected, f"{method} {url} returned {response.status}, expected {expected}: {raw!r}")
        content_type = response.headers.get("Content-Type", "")
        return (json.loads(raw) if raw and "json" in content_type else None), response.headers


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def ready():
    config, _ = request(f"{CONFIG}/patient-service/default")
    properties = config["propertySources"]
    check(any(source["source"].get("dialycore.patient.default-page-size") == 25 for source in properties),
          "Config Server did not return Patient Service's page-size setting")

    registry, _ = request(f"{EUREKA}/eureka/apps")
    registered = {
        app["name"] for app in registry["applications"].get("application", [])
        if any(instance["status"] == "UP" for instance in app["instance"])
    }
    expected = {"PATIENT-SERVICE", "TREATMENT-SERVICE", "GATEWAY"}
    check(expected <= registered, f"Waiting for Eureka: missing {sorted(expected - registered)}")
    request(f"{GATEWAY}/api/patients?limit=1")
    request(f"{GATEWAY}/api/dialysis-sessions?patientId={UUID(int=0)}")
    print(f"Config Server supplied patient settings. Eureka registered {', '.join(sorted(expected))}.")
    print("Both gateway read routes are ready.")


def wait_until_ready():
    deadline = time.monotonic() + 90
    while True:
        try:
            ready()
            return
        except (URLError, TimeoutError, RuntimeError, KeyError) as error:
            if time.monotonic() >= deadline:
                raise RuntimeError(f"Stack did not become ready: {error}") from error
            time.sleep(2)


def compose(*arguments):
    return subprocess.run(
        ["docker", "compose", "-f", str(ROOT / "compose.yml"), *arguments],
        check=True, text=True, stdout=subprocess.PIPE,
    ).stdout.strip()


def sql(service, database, statement):
    return compose("exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1",
                   "-U", database, "-d", database, "-Atc", statement)


def verify_databases(patient_id, session_id):
    patient_db = sql("patient-db", "dialycore_patient", f"""
        SELECT current_database(),
               EXISTS (SELECT 1 FROM patients WHERE patient_id = '{patient_id}'),
               to_regclass('public.dialysis_sessions') IS NULL
    """)
    treatment_db = sql("treatment-db", "dialycore_treatment", f"""
        SELECT current_database(),
               EXISTS (SELECT 1 FROM dialysis_sessions
                       WHERE session_id = '{session_id}' AND patient_id = '{patient_id}'
                         AND vascular_access_id IS NULL AND vascular_access_snapshot IS NULL),
               to_regclass('public.patients') IS NULL,
               NOT EXISTS (SELECT 1 FROM pg_constraint
                           WHERE conrelid = 'dialysis_sessions'::regclass AND contype = 'f'
                             AND (confrelid, conname) IS DISTINCT FROM
                                 ('vascular_access'::regclass, 'dialysis_session_vascular_access_patient'::name))
    """)
    check(patient_db == "dialycore_patient|t|t", f"Unexpected patient database result: {patient_db}")
    check(treatment_db == "dialycore_treatment|t|t|t", f"Unexpected treatment database result: {treatment_db}")
    print("Patient PostgreSQL owns the patient row and has no session table.")
    print("Treatment PostgreSQL owns the session row and any session foreign key targets Treatment-owned vascular access.")


def demonstrate(http_only):
    wait_until_ready()
    patient_api = f"{GATEWAY}/api/patients"
    treatment_api = f"{GATEWAY}/api/dialysis-sessions"
    hospital_number = f"DEMO-HOSP-{secrets.randbelow(1_000_000):06d}"
    government_id = f"DEMO-GOV-{secrets.randbelow(100_000_000):08d}"
    payload = {
        "firstName": "Demo", "middleName": "Academic", "lastName": "Testpatient",
        "dateOfBirth": "1980-04-07", "gender": "UNKNOWN", "bloodGroup": "O+",
        "hospitalPatientNumber": hospital_number, "governmentId": government_id,
    }
    patient, headers = request(patient_api, method="POST", payload=payload, expected=201)
    patient_id = UUID(patient["patientId"])
    check(headers["Location"] == f"/api/patients/{patient_id}", "Incorrect patient Location header")
    read, _ = request(f"{patient_api}/{patient_id}")
    found, _ = request(f"{patient_api}?search={hospital_number}")
    check(read == patient and found == [patient], "Patient GET or search returned unexpected data")
    request(patient_api, method="POST",
            payload={**payload, "governmentId": f"DEMO-GOV-{(int(government_id[-8:]) + 1) % 100_000_000:08d}"},
            expected=409)
    request(patient_api, method="POST",
            payload={**payload, "hospitalPatientNumber": f"DEMO-HOSP-{(int(hospital_number[-6:]) + 1) % 1_000_000:06d}"},
            expected=409)
    request(patient_api, method="POST", payload={**payload, "hospitalPatientNumber": "12345"}, expected=400)
    request(f"{GATEWAY}/internal/patients/{patient_id}", expected=404)
    request(f"{GATEWAY}/api/vascular-accesses?patientId={patient_id}", expected=404)
    print(f"Gateway created, retrieved, and found patient {patient_id}. Validation and uniqueness checks passed.")

    performed = {
        "patientId": str(patient_id), "kind": "PERFORMED", "plannedStartAt": "2026-07-08T08:00:00Z",
        "startedAt": "2026-07-08T08:15:00Z", "endedAt": "2026-07-08T12:15:00Z",
    }
    request(treatment_api, method="POST", payload={**performed, "patientId": str(UUID(int=0))}, expected=422)
    request(treatment_api, method="POST", payload={**performed, "kind": "PLANNED"}, expected=400)
    session, headers = request(treatment_api, method="POST", payload=performed, expected=201)
    session_id = UUID(session["sessionId"])
    request(f"{GATEWAY}/api/treatment-sheets/{session_id}/complications", expected=404)
    request(f"{GATEWAY}/api/treatment-sheets/{session_id}/interventions", expected=404)
    check(headers["Location"] == f"/api/dialysis-sessions/{session_id}", "Incorrect session Location header")
    check(headers["X-Verified-Patient-Number"] == hospital_number, "Treatment did not return the verified patient number")
    read_session, _ = request(f"{treatment_api}/{session_id}")
    plan, _ = request(treatment_api, method="POST", payload={
        "patientId": str(patient_id), "kind": "PLANNED", "plannedStartAt": "2026-07-10T08:00:00Z",
    }, expected=201)
    session_list, _ = request(f"{treatment_api}?patientId={patient_id}")
    check(read_session == session and {entry["sessionId"] for entry in session_list}
          == {str(session_id), plan["sessionId"]}, "Unexpected session detail or list")
    check(plan["kind"] == "PLANNED" and plan.get("startedAt") is None
          and session["kind"] == "PERFORMED" and session["startedAt"], "Session timing did not preserve the plan and actual")
    print(f"Treatment verified {hospital_number} through Patient Service REST and rejected an unknown UUID.")
    print(f"Gateway created and retrieved performed session {session_id} and a separate planned session.")

    if http_only:
        print("HTTP checks passed. SQL ownership checks were skipped.")
    else:
        verify_databases(patient_id, session_id)
        print("All demonstration checks passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--http-only", action="store_true", help="Skip Docker Compose SQL checks for a native stack")
    demonstrate(parser.parse_args().http_only)
