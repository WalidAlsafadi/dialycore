"""Extend and verify the local synthetic cohort through its authorized service APIs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import date
import json
from pathlib import Path
import re
from time import monotonic, sleep
from urllib.parse import urlencode
from uuid import uuid4

import demo_guard
from demo_data import LABEL, Seeder, appointment, connect, expect, locked_manifest, outcome
from final_demo_rbac import CLINICAL, REPORTING, provision
from full_stack import compose, config_dir, verify_workloads


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def wait_for(check, message, timeout=90):
    deadline = monotonic() + timeout
    while monotonic() < deadline:
        result = check()
        if result:
            return result
        sleep(1)
    raise RuntimeError(message)


@contextmanager
def service_outage(docker, directory, service):
    require(service in ("scheduling-service", "audit-service"), "Unexpected outage target.")
    require(demo_guard.require_synthetic(docker, directory)["disposable"],
            "Outage tests run only against a deployment marked disposable.")
    require(compose(docker, directory, "ps", "--status", "running", "-q", service, capture=True),
            f"{service} must already be running.")

    def restore():
        # --wait returns only after the container health check passes again.
        compose(docker, directory, "up", "-d", "--no-deps", "--no-recreate", "--wait", "--wait-timeout", "180",
                service, capture=True)

    try:
        compose(docker, directory, "stop", service, capture=True)
        yield
    except BaseException as failure:
        try:
            restore()
        except Exception as restart:
            raise RuntimeError(f"The {service} outage check failed ({failure}) and the service could not be "
                               f"restored ({restart}).") from failure
        raise
    restore()


def patient_record(seed, patients):
    api = seed.api
    paths = [f"/api/patients/{patient}" for patient in patients]
    clinical = paths[0]
    condition = {"conditionName": "Synthetic recorded condition", "status": "Documented", "notes": LABEL}
    api.call("nurse", clinical + "/medical-conditions", "POST", condition, uuid4(), 403)
    api.call("admin", clinical + "/medical-conditions", expected=403)
    require(api.call("nurse", paths[1] + "/allergy-status")["allergyStatus"] == "UNKNOWN", "Unknown allergy state changed.")
    seed.transition("final/nka", "allergy declarations", paths[2] + "/allergy-status",
                    {"status": "NO_KNOWN_ALLERGIES"}, "allergyStatus", "NO_KNOWN_ALLERGIES", "physician")
    entries = {
        "medical-conditions": condition,
        "allergies": {"substance": "Synthetic substance", "reaction": "Synthetic reaction", "severity": LABEL},
        "surgery-history": {"procedureName": "Synthetic procedure", "procedureDate": "2020-01-01", "hospital": LABEL},
        "emergency-contact": {"contactName": "Synthetic Contact", "relationship": "Synthetic contact", "phoneNumber": "+000 000"},
    }
    for path, body in entries.items():
        seed.write("final/" + path, path, clinical + "/" + path, body, "physician")
        api.call("nurse", clinical + "/" + path)
    require(api.call("nurse", clinical + "/allergy-status")["allergyStatus"] == "KNOWN_ALLERGIES" and
            api.call("nurse", paths[2] + "/allergy-status")["allergyStatus"] == "NO_KNOWN_ALLERGIES",
            "The recorded allergy states are inconsistent.")
    seed.transition("final/inactivate", "patient status changes", paths[3] + "/status",
                    {"status": "TEMPORARILY_INACTIVE", "reason": LABEL},
                    "status", "TEMPORARILY_INACTIVE", "physician")
    require(api.call("nurse", paths[3] + "/status-history")[0]["newStatus"] == "TEMPORARILY_INACTIVE",
            "The lifecycle change was absent from history.")
    require(len(api.call("nurse", "/api/treatment-sheets?" + urlencode({"patientId": patients[3]}))) >= 3,
            "The inactive patient's history is unavailable.")
    api.call("nurse", "/api/treatment-sheets", "POST", {"patientId": patients[3]}, uuid4(), 422)


def vascular(seed, patient):
    api = seed.api
    path = "/api/vascular-accesses"
    body = {"patientId": patient, "site": "Synthetic site", "side": "Synthetic side", "isPrimary": False}
    api.call("nurse", path, "POST", {**body, "establishedDate": "2025-01-01", "accessType": LABEL}, uuid4(), 403)
    old = seed.write("final/access-old", "vascular accesses", path, {
        **body, "accessType": "Synthetic historical access", "establishedDate": "2024-01-01",
    }, "physician")["accessId"]
    current = seed.write("final/access-current", "vascular accesses", path, {
        **body, "accessType": "Synthetic current access", "establishedDate": "2025-01-01",
    }, "physician")["accessId"]
    listing = path + "?" + urlencode({"patientId": patient})
    if "final/access-end" not in seed.receipts:
        api.call("physician", f"{path}/{current}/primary", "PUT")
    seed.transition("final/access-end", "ended vascular accesses", f"{path}/{old}/end",
                    {"endedDate": "2024-12-31"}, "endedDate", "2024-12-31", "physician", "PUT", f"{path}/{old}")
    history = api.call("nurse", listing)
    require(any(row["accessId"] == old and row["endedDate"] == "2024-12-31" for row in history) and
            [row["accessId"] for row in history if row["isPrimary"] and not row.get("endedDate")] == [current],
            "The ended and current access records were not preserved.")
    return current


def concurrent_primary(seed):
    """Race two primary selections on a patient used for nothing else, then restore one fixed state."""
    api = seed.api
    patient = seed.register(90, {
        "firstName": "Demo", "lastName": "Demo Concurrency", "dateOfBirth": "1970-01-01", "gender": "UNKNOWN",
        "hospitalPatientNumber": "DEMO-HOSP-942190", "governmentId": "DEMO-GOV-94210190",
    })["patientId"]
    path = "/api/vascular-accesses"
    first, second = (seed.write(f"final/race-{label}", "vascular accesses", path, {
        "patientId": patient, "accessType": f"Synthetic concurrency access {label}", "site": "Synthetic site",
        "side": "Synthetic side", "establishedDate": "2025-01-01", "isPrimary": False,
    }, "physician")["accessId"] for label in ("a", "b"))
    listing = path + "?" + urlencode({"patientId": patient})

    def primaries():
        return [row["accessId"] for row in api.call("nurse", listing) if row["isPrimary"] and not row.get("endedDate")]

    def select(access):
        return api.request(f"{path}/{access}/primary", api.sessions["physician"]["accessToken"], "PUT")[0]

    api.login("physician")
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            statuses = list(pool.map(select, (first, second)))
        require(200 in statuses and set(statuses) <= {200, 409} and len(primaries()) == 1,
                "Concurrent selection violated the one-current-primary rule.")
    finally:
        api.call("physician", f"{path}/{first}/primary", "PUT")
    require(primaries() == [first], "The concurrency patient was not restored to its fixed state.")
    print("Concurrent primary selection kept exactly one primary access.", flush=True)


def scheduling_outage(seed, patient, docker, directory):
    """A linked draft that is never started, so this check can be repeated indefinitely."""
    api = seed.api
    room = seed.receipts["room/0"]["response"]["roomId"]
    when = date(2026, 12, 17)
    occurrence = appointment(seed, "final/outage-appt", patient, room, when, "DEMO-OUTAGE")
    sheet = seed.write("final/outage-sheet", "treatment sheets", "/api/treatment-sheets",
                       {"patientId": patient, "scheduleOccurrenceId": occurrence})
    path = f"/api/treatment-sheets/{sheet['sessionId']}"
    start = {"revision": sheet["revision"], "state": "IN_PROGRESS",
             "prescriptionVersionId": seed.receipts["p0/rx2"]["response"]["versionId"],
             "startedAt": f"{when}T08:00:00Z", "measurements": {"weightBeforeKg": 70, "notes": LABEL}}
    with service_outage(docker, directory, "scheduling-service"):
        api.call("nurse", path, "PUT", start, expected=503)
        require(api.call("nurse", path)["state"] == "DRAFT", "A failed start changed the draft.")
    wait_for(lambda: api.request("/api/schedule-rooms", api.sessions["nurse"]["accessToken"])[0] == 200,
             "Scheduling did not recover after its targeted outage.")
    print("Scheduling outage rejected the start and left the linked draft unchanged.", flush=True)


def clinical_treatment(seed, patient, access):
    api = seed.api
    history = seed.receipts["p0/visit1/sign"]["response"]
    historical_path = f"/api/treatment-sheets/{history['sessionId']}"
    require(api.call("nurse", historical_path) == history, "The existing signed sheet changed.")
    room = seed.receipts["room/0"]["response"]["roomId"]
    when = date(2026, 12, 16)
    occurrence = appointment(seed, "final/appointment", patient, room, when, "DEMO-FINAL")
    cancelled = appointment(seed, "final/cancel-appt", patient, room, when, "DEMO-FINAL-CANCEL")
    sheet = seed.write("final/sheet", "treatment sheets", "/api/treatment-sheets",
                      {"patientId": patient, "vascularAccessId": access})
    path = f"/api/treatment-sheets/{sheet['sessionId']}"
    version = seed.receipts["p0/rx2"]["response"]["versionId"]
    if "final/link" not in seed.receipts:
        foreign = seed.receipts["p1/future"]["response"]["occurrenceId"]
        api.call("nurse", path, "PUT", {"revision": 0, "state": "DRAFT", "measurements": {},
                                      "scheduleOccurrenceId": foreign}, expected=422)
    linked = seed.transition("final/link", "appointment links", path, {
        "revision": 0, "state": "DRAFT", "measurements": {}, "scheduleOccurrenceId": occurrence,
    }, "scheduleOccurrenceId", occurrence, method="PUT")
    if "final/start" not in seed.receipts:
        api.call("nurse", "/api/treatment-sheets", "POST", {"patientId": patient, "scheduleOccurrenceId": occurrence},
                 uuid4(), 409)
    held = seed.write("final/cancel-draft", "treatment sheets", "/api/treatment-sheets",
                      {"patientId": patient, "scheduleOccurrenceId": cancelled})
    outcome(seed, "final/cancel-outcome", cancelled, "CANCELLED")
    start = {"revision": linked["revision"], "state": "IN_PROGRESS", "prescriptionVersionId": version,
             "startedAt": f"{when}T08:00:00Z", "measurements": {"weightBeforeKg": 70, "bpBeforeSys": 131, "notes": LABEL}}
    api.call("nurse", f"/api/treatment-sheets/{held['sessionId']}", "PUT",
             {**start, "revision": held["revision"]}, expected=422)
    seed.transition("final/start", "treatment starts", path, start, "state", "IN_PROGRESS", method="PUT")
    pending = set()
    def attended():
        status = api.call("nurse", path + "/attendance-delivery")["status"]
        pending.add(status)
        return status == "DELIVERED"
    wait_for(attended, "Attendance delivery did not complete.")
    require(api.call("nurse", f"/api/schedule-occurrences/{occurrence}")["status"] == "ATTENDED" and
            api.call("nurse", f"/api/schedule-occurrences/{cancelled}")["status"] == "CANCELLED",
            "Attendance changed the wrong appointment.")
    monday = seed.receipts["p0/monday"]["response"]["occurrenceId"]
    wednesday = seed.receipts["p0/visit1/slot"]["response"]["occurrenceId"]
    for original, status in ((monday, "MISSED"), (wednesday, "ATTENDED")):
        require(api.call("nurse", f"/api/schedule-occurrences/{original}")["status"] == status,
                "The original Monday or Wednesday history changed.")
    print("Attendance states observed: " + ", ".join(sorted(pending)), flush=True)
    complication = {"complicationType": "Synthetic recorded observation", "severity": LABEL,
                    "occurredAt": f"{when}T09:00:00Z", "outcome": "Synthetic observed outcome"}
    api.call("physician", path + "/complications", "POST", complication, uuid4(), 403)
    item = seed.write("final/complication", "complications", path + "/complications", complication)
    event = seed.write("final/intervention", "interventions", path + "/interventions", {
        "complicationId": item["complicationId"], "interventionType": "Synthetic intervention", "description": LABEL,
        "performedAt": f"{when}T09:10:00Z", "patientResponse": "Synthetic response",
    })
    require(api.call("physician", f"{path}/interventions/{event['interventionId']}")["complicationId"] ==
            item["complicationId"], "The recorded intervention lost its complication.")
    existing = seed.receipts.get("final/finish")
    revision = existing["signature"][3]["revision"] if existing else api.call("nurse", path)["revision"]
    finished = seed.transition("final/finish", "finished treatments", path, {
        "revision": revision, "state": "COMPLETED", "startedAt": start["startedAt"],
        "endedAt": f"{when}T12:00:00Z", "measurements": {**start["measurements"], "weightAfterKg": 68.8},
    }, "state", "COMPLETED", method="PUT")
    def recover_signature():
        current = api.call("nurse", path)
        return current if current.get("signedAt") else None
    seed.write("final/sign", "signatures", path + "/sign", {"revision": finished["revision"]},
               expected=200, keyed=False, recover=recover_signature)
    api.call("nurse", path + "/complications", "POST", complication, uuid4(), 409)
    api.call("nurse", historical_path + "/complications", "POST", complication, uuid4(), 409)


def account_sessions(api):
    api.login("nurse")
    target = api.sessions["nurse"]
    target_id = target["staff"]["sessionId"]
    api.login("nurse")
    current_id = api.sessions["nurse"]["staff"]["sessionId"]
    require({target_id, current_id}.issubset({row["sessionId"] for row in api.call("nurse", "/api/identity/sessions")}),
            "Both new synthetic sessions should be visible to their owner.")
    api.call("nurse", f"/api/identity/sessions/{target_id}/revoke", "POST", expected=204)
    expect(api.request("/api/identity/me", target["accessToken"])[0], 401, "revoked access token")
    expect(api.request("/api/identity/refresh", method="POST",
                       body={"refreshToken": target["refreshToken"]})[0], 401, "revoked refresh token")
    require(api.call("nurse", "/api/identity/me")["sessionId"] == current_id,
            "Revocation affected the other device session.")


def workload(docker, directory, occurrence):
    verify_workloads(docker, directory, False)
    for name, certificate, expected in (("", "workload-treatment", "200"),
                                        ("/attendance", "workload-treatment", "200"),
                                        ("/attendance", "treatment-audit", "401")):
        status = compose(docker, directory, "exec", "-T", "treatment-service", "curl", "-sS", "--max-time", "10",
                         "--cacert", "/run/secrets/workload-ca", "--cert", f"/run/secrets/{certificate}-crt",
                         "--key", f"/run/secrets/{certificate}-key", "-o", "/dev/null", "-w", "%{http_code}", "-X", "POST",
                         "https://identity-service:8443/internal/workload-token" + name, capture=True)
        require(status == expected, "Unexpected service-token issuance result.")
    command = ("exec", "-T", "treatment-service", "curl", "-sS", "--max-time", "10",
               "--cacert", "/run/secrets/workload-ca")
    issued = compose(docker, directory, *command, "--cert", "/run/secrets/workload-treatment-crt",
                     "--key", "/run/secrets/workload-treatment-key", "-X", "POST",
                     "https://identity-service:8443/internal/workload-token", capture=True)
    token = json.loads(issued)["accessToken"]
    require(re.fullmatch(r"[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+){2}", token), "Unexpected service token format.")
    for certificate, expected in (("workload-treatment", "200"), ("treatment-audit", "401")):
        status = compose(docker, directory, *command, "--cert", f"/run/secrets/{certificate}-crt",
                         "--key", f"/run/secrets/{certificate}-key", "-o", "/dev/null", "-w", "%{http_code}",
                         "-K", "-", f"https://scheduling-service:8445/internal/schedule-occurrences/{occurrence}",
                         capture=True, data=f'header = "Authorization: Bearer {token}"\n')
        require(status == expected, "Scheduling did not enforce the expected token certificate binding.")
    print("Treatment lookup and attendance issuance, purpose isolation and certificate-bound Scheduling lookup verified.",
          flush=True)


def reporting(docker, directory, api, profiles, patient, outage):
    path = f"/api/reports/patients/{patient}"
    api.call("admin", path, expected=403)
    baseline = set(profiles["nurse"]["permissions"])
    if "reporting.patient.read" not in baseline:
        api.call("nurse", path, expected=403)
    try:
        provision(docker, directory, REPORTING, temporary=True)
        def ready_report():
            status, data = api.request(path, api.sessions["nurse"]["accessToken"])
            if status in (502, 503, 504):
                return None
            expect(status, 200, "authorized patient report")
            return data
        report = wait_for(ready_report, "Reporting did not become ready for an authorized patient report.")
        require(report["sections"]["treatments"]["records"], "The authorized patient report omitted Treatment history.")
        def complete_month():
            unit = api.call("nurse", "/api/reports/unit/monthly/2026-12")
            available = all(unit[name]["status"] == "AVAILABLE" for name in ("treatments", "appointments"))
            return unit if available else None
        # Scheduling may still be rejoining discovery after its outage check.
        wait_for(complete_month, "The report is missing an authorized monthly summary.")
        api.call("nurse", path + "/print", "POST")
        if outage:
            with service_outage(docker, directory, "audit-service"):
                api.call("nurse", path, expected=503)
                api.call("nurse", path + "/print", "POST", expected=503)
            def audit_available():
                status, _ = api.request(path, api.sessions["nurse"]["accessToken"])
                return status == 200
            wait_for(audit_available, "Audited Reporting did not recover.")
    finally:
        demo_guard.revoke(docker, directory, temporary_only=True)
    require(set(api.call("nurse", "/api/identity/me")["permissions"]) == baseline,
            "Temporary Reporting privileges changed the original permission set.")
    print("Reporting patient, monthly and export preparation verified. Temporary grants were verified removed.",
          flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local-demo", action="store_true", required=True)
    parser.add_argument("--outages", action="store_true",
                        help="Stop and restore Scheduling, and Audit with --reporting. Disposable projects only")
    parser.add_argument("--reporting", action="store_true", help="Use a temporary opt-in for report checks")
    parser.add_argument("--config-dir", type=Path)
    args = parser.parse_args()
    try:
        directory = config_dir(args.config_dir)
        with locked_manifest(directory) as manifest, connect(directory) as (docker, api, profiles):
            require(all(set(codes).issubset(profiles[actor]["permissions"]) for actor, codes in CLINICAL.items()),
                    "Apply the local clinical grant plan before seeding.")
            require(manifest.is_file(), "The verified base cohort must already exist. Run demo_data.py --apply.")
            seed = Seeder(api, manifest, profiles)
            patients = [seed.receipts[f"p{i}"]["response"]["patientId"] for i in range(4)]
            workload(docker, directory, seed.receipts["p0/visit1/slot"]["response"]["occurrenceId"])
            patient_record(seed, patients)
            access = vascular(seed, patients[0])
            concurrent_primary(seed)
            clinical_treatment(seed, patients[0], access)
            if args.outages:
                scheduling_outage(seed, patients[0], docker, directory)
            account_sessions(api)
            if args.reporting:
                reporting(docker, directory, api, profiles, patients[0], args.outages)
            print(json.dumps({"new_seed_writes": seed.new}, sort_keys=True))
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
