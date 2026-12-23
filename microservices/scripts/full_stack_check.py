"""Exercise the unified project and its persistent restart on an isolated Linux CI runner."""

import json
import os
from pathlib import Path
import secrets
from subprocess import check_call
import sys
from time import monotonic, sleep
from uuid import UUID, uuid4

from full_stack import ROOT, compose, thumbprint


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Run this check only in the disposable CI project")
    directory = Path(sys.argv[1]).resolve()
    launch = [sys.executable, "-B", str(ROOT / "scripts/full_stack.py"), "--config-dir", str(directory)]
    browser = all((ROOT.parent / "frontend" / name).is_file() for name in ("Dockerfile", "nginx.conf"))
    start = ["start", *([] if browser else ["--backend-only"])]
    check_call([*launch, *start, "--initialize", "--demo-permissions"])

    def docker(*args, data=None):
        return compose("docker", directory, "--profile", "browser", *args, capture=True, data=data)

    configuration = json.loads(docker("config", "--format", "json"))
    check(configuration["name"] == "dialycore" and len(configuration["volumes"]) == 7,
          "The project name or independent persistent storage changed")
    ports = {name for name, service in configuration["services"].items() if service.get("ports")}
    check(ports == {"frontend"} and configuration["services"]["frontend"]["ports"][0]["host_ip"] == "127.0.0.1",
          "An internal service became host-accessible")
    ids = docker("ps", "--status", "running", "-q").splitlines()
    check(len(ids) == (19 if browser else 18), "Unexpected running container count")

    def local(*args, data=None):
        return docker("exec", "-T", "gateway", "curl", "-sS", "--max-time", "10", *args, data=data)

    def request(path, method="GET", body=None, token=None, key=None):
        options = ["-w", "\n%{http_code}", "-X", method]
        if body is not None:
            options += ["-H", "Content-Type: application/json", "--data-binary", "@-"]
        if token is not None:
            options += ["-H", f"Authorization: Bearer {token}"]
        if key is not None:
            options += ["-H", f"Idempotency-Key: {key}"]
        host = "http://frontend:8080" if browser else "http://127.0.0.1:8088"
        raw, _, code = local(*options, host + path, data=json.dumps(body) if body is not None else None).rpartition("\n")
        return int(code), json.loads(raw) if raw else None

    if browser:
        check_call(["curl", "-fsS", "-o", "/dev/null", "http://127.0.0.1:3000/"])
        check("<html" in local("http://frontend:8080/"), "Nginx did not serve the built frontend")
    services = ("IDENTITY", "PATIENT", "TREATMENT", "ORDERS", "SCHEDULING", "AUDIT", "LABORATORY", "REPORTING")
    deadline = monotonic() + 90
    while True:
        registered = local("-f", "http://discovery-server:8761/eureka/apps")
        missing = [service for service in services if f"<name>{service}-SERVICE</name>" not in registered]
        if not missing:
            break
        check(monotonic() < deadline, f"Services absent from Eureka: {missing}")
        sleep(2)
    check("patient-service" in local("-f", "http://config-server:8888/patient-service/default"),
          "Config Server could not be reached by Docker DNS")

    for route, certificate in (("", "workload-treatment"), ("/attendance", "workload-treatment"),
                               ("/audit", "treatment-audit")):
        code = docker("exec", "-T", "treatment-service", "curl", "-sS", "--max-time", "10", "-o", "/dev/null",
                      "-w", "%{http_code}", "--cacert", "/run/secrets/workload-ca",
                      "--cert", f"/run/secrets/{certificate}-crt", "--key", f"/run/secrets/{certificate}-key",
                      "-X", "POST", "https://identity-service:8443/internal/workload-token" + route)
        check(code == "200", f"Local workload enrollment did not authorize {route or 'lookup'}")

    def wait_request(path, expected, **kwargs):
        deadline = monotonic() + 90
        while True:
            status, body = request(path, **kwargs)
            if status == expected:
                return body
            if status not in (502, 503, 504) or monotonic() >= deadline:
                raise RuntimeError(f"{path} returned {status}; expected {expected}")
            sleep(2)

    env = (directory / "stack.env").read_text(encoding="utf-8").splitlines()
    password = next(line.split("=", 1)[1] for line in env if line.startswith("DEMO_NURSE_PASSWORD="))
    login = {"username": "demo-nurse", "password": password, "deviceLabel": "Unified CI"}
    check(request("/api/patients")[0] == 401, "Anonymous Patient request was accepted")
    session = wait_request("/api/identity/login", 200, method="POST", body=login)
    refresh = wait_request("/api/identity/refresh", 200, method="POST", body={"refreshToken": session["refreshToken"]})
    token = refresh["accessToken"]
    body = {"firstName": "Demo", "lastName": "Unified", "dateOfBirth": "1980-01-01", "gender": "UNKNOWN",
            "hospitalPatientNumber": f"DEMO-HOSP-{secrets.randbelow(1_000_000):06d}",
            "governmentId": f"DEMO-GOV-{secrets.randbelow(100_000_000):08d}"}
    patient = wait_request("/api/patients", 201, method="POST", body=body, token=token)
    check(request("/api/patients", method="POST", body=body, token=token)[0] == 409,
          "Patient registration did not prevent a duplicate")
    room = {"roomName": f"Demo unified {uuid4()}", "machineCapacity": 1}
    key = uuid4()
    created = wait_request("/api/schedule-rooms", 201, method="POST", body=room, token=token, key=key)
    check(request("/api/schedule-rooms", method="POST", body=room, token=token, key=key) == (201, created),
          "The same idempotent Scheduling request did not replay")
    patient_id = patient["patientId"]
    report = f"/api/reports/patients/{patient_id}"
    wait_request(report, 403, token=token)
    before = thumbprint(directory, "reporting-audit")
    check_call([*launch, "stop"])
    check_call([*launch, *start, "--no-build", "--demo-reporting"])
    check(thumbprint(directory, "reporting-audit") == before, "Restart changed the Reporting certificate")
    wait_request(f"/api/patients/{patient_id}", 200, token=token)
    evidence = UUID(wait_request(report, 200, token=token)["reportId"])
    event = docker("exec", "-T", "audit-db", "psql", "-X", "-qAt", "-U", "dialycore_audit", "-c",
                   f"SELECT event_id FROM audit_event WHERE action = 'REPORT_GENERATED' AND event_id = '{evidence}'")
    check(event == str(evidence), "Report was not durably acknowledged after restart")
    print(f"Unified Compose passed. Persistent restart, workload TLS and audited Reporting verified; Nginx={browser}.")


if __name__ == "__main__":
    main()
