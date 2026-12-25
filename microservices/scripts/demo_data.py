"""Populate the local DialyCore deployment using its authenticated owner APIs."""

import argparse
import ast
from collections import Counter
from contextlib import contextmanager
from datetime import date, timedelta
import json
import os
from pathlib import Path
import sys
from time import monotonic, sleep
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from uuid import NAMESPACE_URL, uuid5

import demo_guard
import full_stack
from full_stack import ROOT, compose, config_dir, local_docker, tool


ORIGIN = f"http://127.0.0.1:{full_stack.FRONTEND_PORT}"
SESSION_FILE = "demo-sessions.json"
DATASET = "dialycore-academic-cohort-v1"
LABEL = "Synthetic academic demonstration"
ROLES = {"nurse": ("demo-nurse", "NURSE"), "physician": ("demo-physician", "PHYSICIAN"),
         "admin": ("demo-admin", "SYSTEM_ADMIN")}


class RefuseRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class LocalApi:
    def __init__(self, credentials, journal=None):
        self.credentials = credentials
        self.sessions = {}
        # Session identifiers only, never tokens. A later run revokes what an interrupted run left open.
        self.journal = journal
        self.opened = json.loads(journal.read_text(encoding="utf-8")) if journal and journal.is_file() else []
        self.http = build_opener(ProxyHandler({}), RefuseRedirects())

    def request(self, path, token=None, method="GET", body=None, key=None):
        if not path.startswith("/api/"):
            raise RuntimeError("Only local Gateway API paths are allowed.")
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if body is not None:
            headers["Content-Type"] = "application/json"
        if key:
            headers["Idempotency-Key"] = str(key)
        request = Request(ORIGIN + path, data=json.dumps(body).encode() if body is not None else None,
                          headers=headers, method=method)
        try:
            response = self.http.open(request, timeout=20)
        except HTTPError as failure:
            return failure.code, None
        with response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    def login(self, actor):
        username, _ = ROLES[actor]
        status, result = self.request("/api/identity/login", method="POST", body={
            "username": username, "password": self.credentials[actor], "deviceLabel": "Academic dataset seeder",
        })
        expect(status, 200, f"sign-in for {username}")
        self.sessions[actor] = result
        self.opened.append([actor, result["staff"]["sessionId"]])
        self._record()

    def _record(self):
        if self.journal:
            self.journal.write_text(json.dumps(self.opened), encoding="utf-8")

    def close(self):
        """Revoke every session this tooling opened and confirm that its token stopped working."""
        failures = []
        for actor in sorted({actor for actor, _ in self.opened}):
            try:
                # A fresh sign-in avoids depending on an access token that may have expired.
                self.login(actor)
                current = self.sessions[actor]["staff"]["sessionId"]
                pending = {session for owner, session in self.opened if owner == actor}
                # The session in use is revoked last, because it authorizes the other revocations.
                for session in sorted(pending, key=lambda item: item == current):
                    status = self.request(f"/api/identity/sessions/{session}/revoke",
                                          self.sessions[actor]["accessToken"], "POST")[0]
                    if status not in (204, 404):
                        raise RuntimeError(f"Revocation returned HTTP {status}")
                expect(self.request("/api/identity/me", self.sessions[actor]["accessToken"])[0], 401,
                       f"revoked {actor} session")
                self.opened = [entry for entry in self.opened if entry[0] != actor]
                del self.sessions[actor]
                self._record()
            except (RuntimeError, OSError) as failure:
                failures.append(f"{actor}: {failure}")
        if failures:
            raise RuntimeError("Some tooling sessions remain open and will be retried next run. " + "; ".join(failures))

    def call(self, actor, path, method="GET", body=None, key=None, expected=200):
        token = self.sessions[actor]["accessToken"] if actor else None
        status, result = self.request(path, token, method, body, key)
        if actor and status == 401 and expected != 401:
            refreshed, session = self.request("/api/identity/refresh", method="POST",
                                              body={"refreshToken": self.sessions[actor]["refreshToken"]})
            expect(refreshed, 200, f"refresh for {actor}")
            self.sessions[actor] = session
            status, result = self.request(path, session["accessToken"], method, body, key)
        expect(status, expected, f"{actor or 'anonymous'} {method} {path}")
        return result


def expect(actual, expected, operation):
    if actual != expected:
        raise RuntimeError(f"{operation} returned HTTP {actual}, expected {expected}")


def verify_identities(api, accounts):
    """Check each signed-in account against the database row, its role and its expected privileges."""
    profiles = {}
    for actor, (username, role) in ROLES.items():
        api.login(actor)
        profile = api.call(actor, "/api/identity/me")
        account = accounts[username]
        permissions = set(profile["permissions"])
        if (profile["staffId"] != account["staffId"] or profile["displayName"] != account["displayName"]
                or profile["roles"] != [role] or not account["active"]):
            raise RuntimeError(f"Unexpected synthetic identity for {username}.")
        if actor == "admin" and permissions != {"identity.staff.manage"}:
            raise RuntimeError("The synthetic administrator holds more than Identity management.")
        if actor != "admin" and ("identity.staff.manage" in permissions or "scheduling.attendance.confirm" in permissions):
            raise RuntimeError(f"Unexpected administrative or workload permission for {username}.")
        profiles[actor] = profile
    return profiles


@contextmanager
def connect(directory):
    """Yield an authenticated API for a verified synthetic deployment, then revoke its sessions."""
    docker = tool("docker")
    local_docker(docker)
    port = compose(docker, directory, "--profile", "browser", "port", "frontend", "8080", capture=True)
    if port != f"127.0.0.1:{full_stack.FRONTEND_PORT}":
        raise RuntimeError(f"The {full_stack.PROJECT} frontend does not own the expected loopback port.")
    demo_guard.require_synthetic(docker, directory)
    accounts = demo_guard.require_synthetic_accounts(docker, directory)
    # Temporary grants left by an interrupted verification are removed before anything else happens.
    recovered = demo_guard.revoke(docker, directory, temporary_only=True)
    if recovered:
        print(f"Removed {len(recovered)} temporary grants left by an earlier interrupted run.", flush=True)
    config = dict(line.split("=", 1) for line in (directory / "stack.env").read_text(encoding="utf-8").splitlines()
                  if "=" in line)
    api = LocalApi({actor: config[f"DEMO_{actor.upper()}_PASSWORD"] for actor in ROLES}, directory / SESSION_FILE)
    try:
        yield docker, api, verify_identities(api, accounts)
    finally:
        api.close()


@contextmanager
def locked_manifest(directory):
    state = directory / f"{DATASET}.json"
    lock = state.with_suffix(".lock")
    with lock.open("x", encoding="utf-8"):
        pass
    try:
        yield state
    finally:
        lock.unlink()


def upgrade_identifiers(value):
    """Apply Patient Service migration V4 to receipts written before it, so that replay still matches."""
    if isinstance(value, dict):
        upgraded = {key: upgrade_identifiers(item) for key, item in value.items()}
        # Only records that V4 rewrote: a later record may use any surname.
        if isinstance(upgraded.get("lastName"), str) and str(value.get("hospitalPatientNumber")).startswith("DEMO-HOSP-"):
            upgraded["lastName"] = upgraded["lastName"].removeprefix("Demo ")
        return upgraded
    if isinstance(value, list):
        return [upgrade_identifiers(item) for item in value]
    if isinstance(value, str):
        return value.replace("DEMO-HOSP-", "DC-").replace("DEMO-GOV-", "ZZ-")
    return value


class Seeder:
    def __init__(self, api, path, profiles):
        self.api = api
        self.path = path
        self.profiles = profiles
        self.actors = {actor: profile["staffId"] for actor, profile in profiles.items()}
        self.state = upgrade_identifiers(json.loads(path.read_text(encoding="utf-8"))) if path.exists() else {
            "dataset": DATASET, "staff": self.actors, "receipts": {},
        }
        if self.state["dataset"] != DATASET or self.state["staff"] != self.actors:
            raise RuntimeError("The seed manifest belongs to a different Identity dataset.")
        self.receipts = self.state["receipts"]
        self.dataset = DATASET
        self.new = Counter()
        self.skipped = set()

    def save(self, name=None):
        temp = self.path.with_suffix(".tmp")
        with temp.open("w", encoding="utf-8") as handle:
            json.dump(self.state, handle, ensure_ascii=False)
            handle.flush()
            os.fsync(handle.fileno())
        temp.replace(self.path)

    def allowed(self, section, **requirements):
        missing = [f"{actor}/{name}" for actor, names in requirements.items() for name in names
                   if name not in self.profiles[actor]["permissions"]]
        if missing:
            self.skipped.add(f"{section} ({', '.join(missing)})")
        return not missing

    def write(self, name, group, path, body=None, actor="nurse", method="POST", expected=201,
              keyed=True, recover=None):
        signature = [actor, method, path, body]
        existing = self.receipts.get(name)
        if existing:
            if existing["signature"] != signature:
                raise RuntimeError(f"Seed operation {name} changed after its first attempt.")
            if "response" in existing:
                return existing["response"]
            if not keyed and recover is None:
                raise RuntimeError(f"Uncertain non-replayable seed operation {name}; reconcile with its owning API.")
        else:
            self.receipts[name] = {"signature": signature, "group": group}
            self.save(name)
        response = recover() if recover else None
        if response is None:
            key = uuid5(NAMESPACE_URL, f"{self.dataset}/{name}") if keyed else None
            try:
                response = self.api.call(actor, path, method, body, key, expected)
            except (RuntimeError, OSError) as failure:
                raise RuntimeError(f"Seed operation {name}: {failure}") from failure
            self.new[group] += 1
        self.receipts[name]["response"] = response
        self.save(name)
        return response

    def transition(self, name, group, path, body, field, value, actor="nurse", method="PATCH", read_path=None):
        def recover():
            current = self.api.call(actor, read_path or path)
            return current if current.get(field) == value else None

        return self.write(name, group, path, body, actor, method, 200, keyed=False, recover=recover)

    def register(self, number, body):
        path = "/api/patients"

        def recover():
            matches = self.api.call("nurse", path + "?" + urlencode({"search": body["hospitalPatientNumber"]}))
            for patient in matches:
                if patient["hospitalPatientNumber"] == body["hospitalPatientNumber"]:
                    if any(patient.get(field) != value for field, value in body.items()):
                        raise RuntimeError("Reserved synthetic patient number belongs to a different record.")
                    return patient
            return None

        return self.write(f"p{number}", "patients", path, body, keyed=False, recover=recover)


def patient_fixtures():
    # Read only the fictional name and blood-group literals from the legacy fixture.
    legacy = ast.parse((ROOT.parent / "backend/generate_demo_data.py").read_text(encoding="utf-8"))
    fields = {"MALE_NAMES", "FEMALE_NAMES", "FAMILY_NAMES", "BLOOD_GROUPS"}
    literals = {node.targets[0].id: ast.literal_eval(node.value) for node in legacy.body
                if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                and node.targets[0].id in fields}
    for index in range(32):
        gender = "MALE" if index % 2 == 0 else "FEMALE"
        names = literals[gender + "_NAMES"]
        family_names = literals["FAMILY_NAMES"]
        yield index, {
            "firstName": names[index // 2], "lastName": family_names[index % len(family_names)],
            "dateOfBirth": date(1954 + index, 1 + index % 12, 1 + index % 23).isoformat(),
            "gender": gender, "bloodGroup": literals["BLOOD_GROUPS"][index % len(literals["BLOOD_GROUPS"])],
            "hospitalPatientNumber": f"DC-{942100 + index:06d}",
            "governmentId": f"ZZ-{94210000 + index:08d}",
        }


def catalog(seed):
    if not seed.allowed("medication catalog", nurse=("orders.catalog.submit",),
                        physician=("orders.catalog.approve",)):
        return []
    variants = []

    def activate(name, collection, identifier, identifier_field, label):
        def recover():
            found = seed.api.call("physician", collection + "?" + urlencode({
                "search": label, "includeInactive": "true",
            }))
            return next((row for row in found if row[identifier_field] == identifier and row["active"]), None)

        seed.write(name + "/activate", "catalog activations", f"{collection}/{identifier}/activation",
                   {"active": True}, "physician", expected=200, keyed=False, recover=recover)

    for index, label in enumerate(("Aster", "Linden", "Sable")):
        name = f"catalog/{index}"
        title = f"Demo {label} fixture"
        product = seed.write(name, "medications", "/api/medications",
                             {"genericName": title, "description": LABEL})
        path = "/api/medications/" + product["medicationId"]
        activate(name, "/api/medications", product["medicationId"], "medicationId", title)
        for strength in (20, 40):
            variant_name = f"{name}/{strength}"
            variant = seed.write(variant_name, "variants", path + "/variants",
                                 {"strengthValue": strength, "strengthUnit": "mg", "dosageForm": "tablet"})
            activate(variant_name, "/api/medications/variants", variant["variantId"], "variantId", title)
            variants.append(variant["variantId"])
    return variants


def fixed_time(day, hour):
    return f"{day}T{hour:02}:00:00Z"


def appointment(seed, name, patient, room, day, period="DEMO-AM", slot=None):
    body = {"slotId": slot, "appointmentDate": str(day)} if slot else {
        "patientId": patient, "roomId": room, "appointmentDate": str(day), "period": period,
    }
    row = seed.write(name, "appointments", "/api/schedule-occurrences", body)
    return row["occurrenceId"]


def outcome(seed, name, occurrence, status):
    path = f"/api/schedule-occurrences/{occurrence}"
    return seed.write(name, "appointment outcomes", path + "/status", {"status": status, "reason": LABEL},
                      method="PATCH", expected=200)


def prescription(seed, name, patient, weight, parent=None):
    body = {"patientId": patient, "settings": {"dryWeightKg": weight, "orderedDurationHours": 4,
            "frequencyPerWeek": 3, "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400, "dialyzerType": LABEL}}
    if parent:
        body["prescriptionId"] = parent
    version = seed.write(name, "prescription versions", "/api/prescriptions", body, "physician")
    path = "/api/prescriptions/" + version["versionId"]
    seed.transition(name + "/issue", "prescription issues", path + "/issue", {},
                    "status", "ISSUED", actor="physician", method="POST", read_path=path)
    # Orders returns the existing acknowledgment for this version and nurse on replay.
    seed.write(name + "/ack", "nurse acknowledgments", path + "/acknowledgments", {},
               expected=200, keyed=False, recover=lambda: None)
    return version


def treatment(seed, name, patient, day, version, offset, occurrence, early, record_events, access):
    body = {"patientId": patient}
    if occurrence:
        body["scheduleOccurrenceId"] = occurrence
    if access:
        body["vascularAccessId"] = access
    draft = seed.write(name, "treatment sheets", "/api/treatment-sheets", body)
    path = "/api/treatment-sheets/" + draft["sessionId"]
    before = 65 + offset % 12
    start = {"revision": 0, "state": "IN_PROGRESS", "startedAt": fixed_time(day, 8),
             "prescriptionVersionId": version, "measurements": {
                 "weightBeforeKg": before, "bpBeforeSys": 132 + offset % 12, "bpBeforeDia": 76, "notes": LABEL,
             }}
    started = seed.transition(name + "/start", "treatment starts", path, start,
                              "state", "IN_PROGRESS", method="PUT")
    if record_events:
        item = seed.write(name + "/event", "complications", path + "/complications", {
            "complicationType": "Synthetic observation", "severity": "Synthetic documented severity",
            "occurredAt": fixed_time(day, 9), "outcome": "Synthetic recorded outcome",
        })
        seed.write(name + "/action", "interventions", path + "/interventions", {
            "complicationId": item["complicationId"], "interventionType": "Synthetic intervention",
            "description": LABEL, "performedAt": fixed_time(day, 9), "patientResponse": "Synthetic response",
        })
    state = "TERMINATED_EARLY" if early else "COMPLETED"
    prior_finish = seed.receipts.get(name + "/finish")
    revision = (prior_finish["signature"][3]["revision"] if prior_finish else
                seed.api.call("nurse", path)["revision"] if record_events else started["revision"])
    finish = {"startedAt": start["startedAt"], "revision": revision, "state": state,
              "endedAt": fixed_time(day, 10 if early else 12),
              "measurements": {**start["measurements"], "weightAfterKg": before - 1.2,
                               "bpAfterSys": 123 + offset % 10, "bpAfterDia": 72}}
    if early:
        finish["terminationReason"] = "Synthetic early termination"
    saved = seed.transition(name + "/finish", "finished treatments", path, finish, "state", state, method="PUT")

    def recover_signature():
        current = seed.api.call("nurse", path)
        return current if current.get("signedAt") else None

    return seed.write(name + "/sign", "signatures", path + "/sign", {"revision": saved["revision"]},
                      expected=200, keyed=False, recover=recover_signature)


def patient_history(seed, prefix, path, index):
    if seed.allowed("patient clinical history", nurse=("patient.clinical.read", "patient.clinical.write")):
        seed.write(prefix + "/condition", "medical conditions", path + "/medical-conditions", {
            "conditionName": "Synthetic condition", "status": "Documented", "notes": LABEL,
        })
        seed.write(prefix + "/contact", "emergency contacts", path + "/emergency-contact", {
            "contactName": "Synthetic Contact", "relationship": "Synthetic contact", "phoneNumber": "+000 000",
        })
        if index % 2:
            seed.write(prefix + "/surgery", "surgery history", path + "/surgery-history", {
                "procedureName": "Synthetic procedure", "procedureDate": "2020-01-01", "hospital": LABEL,
            })
            seed.write(prefix + "/allergy", "allergies", path + "/allergies", {
                "substance": "Synthetic substance", "reaction": "Synthetic reaction", "severity": "Synthetic severity",
            })
        else:
            seed.transition(prefix + "/allergy-status", "allergy declarations", path + "/allergy-status",
                            {"status": "NO_KNOWN_ALLERGIES"}, "allergyStatus", "NO_KNOWN_ALLERGIES")


def laboratory(seed, prefix, patient, index, sheet):
    collected, reported, corrected = (fixed_time(date(2026, 12, 9), hour) for hour in (7, 13, 14))
    sample = {"patientId": patient, "laboratoryName": LABEL, "collectedAt": collected}
    if seed.allowed("laboratory investigations", nurse=("laboratory.read", "laboratory.create")):
        investigation = seed.write(prefix + "/lab", "investigations", "/api/lab-investigations", {
            **sample, "testName": "Synthetic laboratory observation", "testCode": "DEMO", "specimen": "Synthetic sample",
        })
        path = f"/api/lab-investigations/{investigation['investigationId']}/results"
        values = {"qualitativeResult": "UNKNOWN"} if index % 2 == 0 else {
            "numericResult": 12.5 + index / 10, "unit": "synthetic-unit",
        }
        initial = seed.write(prefix + "/lab/result", "investigation results", path, {
            **values, "resultStatus": "PRELIMINARY", "reportedAt": reported,
        })
        if index % 2 == 0 and seed.allowed("laboratory corrections", physician=("laboratory.correct",)):
            seed.write(prefix + "/lab/correction", "investigation results",
                       f"{path}/{initial['versionId']}/corrections", {
                           "result": {"qualitativeResult": "NEGATIVE", "resultStatus": "FINAL", "reportedAt": corrected},
                           "correctionReason": LABEL,
                       }, "physician")
    if seed.allowed("serology", nurse=("laboratory.serology.read", "laboratory.serology.create")):
        record = seed.write(prefix + "/serology", "serology records", "/api/viral-serologies", {
            **sample, "testMarker": "HBsAg",
        })
        path = f"/api/viral-serologies/{record['serologyId']}/results"
        result = "UNKNOWN" if index % 2 == 0 else "NEGATIVE"
        original = seed.write(prefix + "/serology/result", "serology results", path,
                              {"result": result, "reportedAt": reported})
        if result == "UNKNOWN" and seed.allowed("serology corrections", physician=("laboratory.serology.correct",)):
            seed.write(prefix + "/serology/correction", "serology results",
                       f"{path}/{original['versionId']}/corrections", {
                           "result": {"result": "NEGATIVE", "reportedAt": corrected}, "correctionReason": LABEL,
                       }, "physician")
    if index < 4 and seed.allowed("cultures", nurse=("laboratory.culture.read", "laboratory.culture.create")):
        culture = seed.write(prefix + "/culture", "cultures", "/api/lab-cultures", {
            **sample, "sessionId": sheet, "specimen": "Synthetic sample",
        })
        path = f"/api/lab-cultures/{culture['cultureId']}/reports"
        first = seed.write(prefix + "/culture/report", "culture reports", path, {
            "reportStatus": "PRELIMINARY", "cultureResult": "UNKNOWN", "reportedAt": reported,
            "susceptibilities": [{"antimicrobialName": "Synthetic label A", "interpretation": "S"},
                                 {"antimicrobialName": "Synthetic label B", "interpretation": "I"}],
        })
        if index % 2 == 0 and seed.allowed("culture corrections", physician=("laboratory.culture.correct",)):
            seed.write(prefix + "/culture/correction", "culture reports",
                       f"{path}/{first['report']['versionId']}/corrections", {
                           "report": {"reportStatus": "FINAL", "cultureResult": "Synthetic revised observation",
                                      "reportedAt": corrected, "susceptibilities": [
                                          {"antimicrobialName": "Synthetic label A", "interpretation": "R"},
                                      ]}, "correctionReason": LABEL,
                       }, "physician")


def populate(seed):
    cohort = [(index, seed.register(index, body)) for index, body in patient_fixtures()]
    variants = catalog(seed)
    scheduling = seed.allowed("scheduling", nurse=("scheduling.read", "scheduling.book", "scheduling.outcomes",
                                                  "scheduling.resources"))
    rooms = [seed.write(f"room/{number}", "rooms", "/api/schedule-rooms", {
        "roomName": f"Demo Dialysis Room {letter}", "machineCapacity": 8,
    })["roomId"] for number, letter in enumerate(("A", "B"))] if scheduling else []
    if rooms:
        seed.write("room/0/override", "capacity overrides", f"/api/schedule-rooms/{rooms[0]}/capacity-overrides", {
            "effectiveDate": "2027-01-06", "period": "DEMO-AM", "availableMachines": 6, "reason": LABEL,
        })
    events = seed.allowed("session events", nurse=("treatment.session-events.record",))
    can_use_access = seed.allowed("vascular access", nurse=("treatment.access.read", "treatment.access.approve",
                                                           "treatment.access.manage", "treatment.access.use"))
    dates = [date(2026, 11, 25), date(2026, 12, 9), date(2026, 12, 14)]
    for index, patient in cohort:
        prefix, patient_id = f"p{index}", patient["patientId"]
        patient_path = f"/api/patients/{patient_id}"
        if index < 8:
            patient_history(seed, prefix, patient_path, index)
        if index >= 16:
            continue
        print(f"Verifying or seeding longitudinal example {index + 1}/16", flush=True)
        room = rooms[index % 2] if rooms else None
        access = None
        if index < 4 and can_use_access:
            archived = seed.write(prefix + "/old-access", "vascular accesses", "/api/vascular-accesses", {
                "patientId": patient_id, "accessType": "Synthetic historical access", "site": "Synthetic site",
                "side": "Synthetic side", "establishedDate": "2024-01-01", "isPrimary": False,
            })
            archived_path = f"/api/vascular-accesses/{archived['accessId']}"
            seed.transition(prefix + "/end-access", "ended vascular accesses", archived_path + "/end",
                            {"endedDate": "2024-12-31"}, "endedDate", "2024-12-31",
                            method="PUT", read_path=archived_path)
            first = seed.write(prefix + "/access", "vascular accesses", "/api/vascular-accesses", {
                "patientId": patient_id, "accessType": "Synthetic access", "site": "Synthetic site",
                "side": "Synthetic side", "establishedDate": "2025-01-01", "isPrimary": True,
            })
            access = first["accessId"]
        version = prescription(seed, prefix + "/rx1", patient_id, 65 + index % 12)
        slots = {}
        if room:
            base = seed.write(prefix + "/weekly", "recurring schedules", "/api/recurring-schedules", {
                "patientId": patient_id, "effectiveFrom": "2026-11-23", "slots": [
                    {"roomId": room, "dayOfWeek": weekday, "period": "DEMO-AM", "plannedDurationHours": 4}
                    for weekday in (1, 3)
                ],
            })
            slots = {row["dayOfWeek"]: row["slotId"] for row in base["slots"]}
        if room and index < 4:
            missed = appointment(seed, prefix + "/monday", patient_id, room, date(2026, 12, 7), slot=slots[1])
            outcome(seed, prefix + "/monday/miss", missed, "MISSED")
        last = None
        for ordinal, day in enumerate(dates):
            if ordinal == 1:
                version = prescription(seed, prefix + "/rx2", patient_id, 66 + index % 12, version["prescriptionId"])
            name = f"{prefix}/visit{ordinal}"
            occurrence = appointment(seed, name + "/slot", patient_id, room, day, slot=slots[day.isoweekday()]) if room else None
            last = treatment(seed, name, patient_id, day, version["versionId"], index + ordinal,
                             occurrence, index % 5 == 0 and ordinal == 2,
                             events and index < 4 and ordinal == 2 and
                             (name + "/event" in seed.receipts or name + "/sign" not in seed.receipts), access)
        if room:
            appointment(seed, prefix + "/future", patient_id, room, date(2027, 1, 4), slot=slots[1])
            if index == 0:
                cancelled = appointment(seed, prefix + "/cancelled", patient_id, room, date(2026, 12, 21), "DEMO-PM")
                outcome(seed, prefix + "/cancelled/mark", cancelled, "CANCELLED")
                moved = appointment(seed, prefix + "/moved", patient_id, room, date(2026, 12, 22), "DEMO-PM")
                seed.write(prefix + "/replacement", "explicit replacements", "/api/schedule-exceptions", {
                    "occurrenceId": moved, "roomId": room, "appointmentDate": "2026-12-23",
                    "period": "DEMO-PM", "reason": LABEL,
                })
        if index < 12 and variants:
            order = {
                "patientId": patient_id, "variantId": variants[index % len(variants)],
                "prescribedDose": 10 + index, "doseUnit": "mg", "administrationRoute": "Synthetic route",
                "frequency": "Synthetic schedule", "datePrescribed": "2026-12-09",
            }
            original = seed.write(prefix + "/medication", "medication orders", "/api/medication-orders", order, "physician")
            if index < 3:
                path = f"/api/medication-orders/{original['orderId']}"
                seed.transition(prefix + "/medication/stop", "medication discontinuations", path + "/discontinue",
                                {"reason": LABEL}, "courseStatus", "DISCONTINUED", "physician", "POST", path)
                seed.write(prefix + "/medication/renewal", "medication orders", "/api/medication-orders",
                           {**order, "datePrescribed": "2026-12-14"}, "physician")
        if index < 8:
            laboratory(seed, prefix, patient_id, index, last["sessionId"])
        if index in (12, 13, 14, 15) and seed.allowed("lifecycle history", nurse=("patient.lifecycle.read",
                                                                                "patient.lifecycle.write")):
            status = ("TEMPORARILY_INACTIVE", "TRANSFERRED", "DIALYSIS_DISCONTINUED", "DECEASED")[index - 12]
            body = {"status": status, "reason": LABEL}
            if status == "DIALYSIS_DISCONTINUED":
                body["discontinuationReason"] = "KIDNEY_TRANSPLANTATION"
            seed.transition(prefix + "/lifecycle", "patient lifecycle changes", patient_path + "/status",
                            body, "status", status)


def verify(seed):
    receipt = seed.receipts
    if not receipt:
        raise RuntimeError("No seeded records are recorded in the local manifest.")

    def row(name):
        return receipt[name]["response"]

    def check(condition, message):
        if not condition:
            raise RuntimeError(message)

    patient = row("p0")["patientId"]
    check(seed.api.call("nurse", f"/api/patients/{patient}")["hospitalPatientNumber"] ==
          row("p0")["hospitalPatientNumber"], "The seeded Patient record was lost.")
    sheet = row("p0/visit1/sign")
    sheet_path = f"/api/treatment-sheets/{sheet['sessionId']}"
    saved = seed.api.call("nurse", sheet_path)
    check(saved["patientId"] == patient and saved["signedAt"] and saved["measurements"]["weightBeforeKg"],
          "Treatment linkage, signature or measurements were lost.")
    source = seed.api.call("nurse", "/api/treatment-sheets?" + urlencode({"patientId": patient}))
    expected = {row(f"p0/visit{number}/sign")["sessionId"] for number in range(3)}
    longitudinal = [entry for entry in source if entry["sessionId"] in expected]
    check({entry["sessionId"] for entry in longitudinal} == expected and
          {entry["startedAt"][:7] for entry in longitudinal} == {"2026-11", "2026-12"} and
          {entry["state"] for entry in longitudinal} == {"COMPLETED", "TERMINATED_EARLY"},
          "Treatment report sources lost monthly records or recorded outcomes.")
    versions = seed.api.call("nurse", "/api/prescriptions?" + urlencode({"patientId": patient}))
    check({(entry["versionNumber"], entry["status"]) for entry in versions} ==
          {(1, "SUPERSEDED"), (2, "ISSUED")}, "Prescription versions or status history changed.")
    if "p0/monday" in receipt:
        monday = row("p0/monday")["occurrenceId"]
        wednesday = row("p0/visit1/slot")["occurrenceId"]
        deadline = monotonic() + 45
        while True:
            attendance = seed.api.call("nurse", f"/api/schedule-occurrences/{wednesday}")
            if attendance["status"] == "ATTENDED":
                break
            check(monotonic() < deadline, "Scheduling did not confirm Treatment attendance.")
            sleep(1)
        check(saved["scheduleOccurrenceId"] == wednesday and attendance["patientId"] == patient and
              seed.api.call("nurse", f"/api/schedule-occurrences/{monday}")["status"] == "MISSED",
              "Monday MISSED and Wednesday ATTENDED were not independently preserved.")
        replacement = row("p0/replacement")
        source = seed.api.call("nurse", f"/api/schedule-occurrences/{replacement['occurrenceId']}")
        target = seed.api.call("nurse", f"/api/schedule-occurrences/{replacement['replacementOccurrenceId']}")
        check(source["status"] == "RESCHEDULED" and target["status"] == "SCHEDULED" and
              source["patientId"] == target["patientId"] == patient, "Explicit replacement linkage changed.")
    if "p0/medication" in receipt:
        order_id = row("p0/medication")["orderId"]
        order = seed.api.call("nurse", f"/api/medication-orders/{order_id}")
        check(order["patientId"] == patient and order["prescribedDose"] != order["strengthValueSnapshot"],
              "The seeded order lost its owner or conflated dose and product strength.")
        if "p0/medication/renewal" in receipt:
            check(order["courseStatus"] == "DISCONTINUED" and
                  row("p0/medication/renewal")["orderId"] != order_id, "Renewal did not preserve course history.")
    if "p0/lab/correction" in receipt:
        investigation = row("p0/lab")["investigationId"]
        path = f"/api/lab-investigations/{investigation}/results"
        history = seed.api.call("nurse", path)
        check([(item["versionNumber"], item["qualitativeResult"]) for item in history] ==
              [(2, "NEGATIVE"), (1, "UNKNOWN")], "Laboratory correction overwrote the original result.")
    if "p0/serology/correction" in receipt:
        record = row("p0/serology")["serologyId"]
        history = seed.api.call("nurse", f"/api/viral-serologies/{record}/results")
        check([(item["versionNumber"], item["result"]) for item in history] ==
              [(2, "NEGATIVE"), (1, "UNKNOWN")], "Serology correction overwrote the original result.")
    if "p0/culture/correction" in receipt:
        culture = row("p0/culture")["cultureId"]
        path = f"/api/lab-cultures/{culture}/reports"
        for label, interpretation in (("report", "S"), ("correction", "R")):
            version = row("p0/culture/" + label)["report"]["versionId"]
            detail = seed.api.call("nurse", f"{path}/{version}")
            check(detail["susceptibilities"][0]["interpretation"] == interpretation,
                  "Culture susceptibility was lost from its specific version.")
    if "reporting.patient.read" not in seed.profiles["nurse"]["permissions"]:
        seed.api.call("nurse", f"/api/reports/patients/{patient}", expected=403)
    print("Owner API verification passed for the preserved synthetic records.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="Print the plan without accessing the deployment (default)")
    mode.add_argument("--apply", action="store_true")
    mode.add_argument("--verify", action="store_true", help="Check the previously seeded owner records")
    parser.add_argument("--local-demo", action="store_true", help="Explicitly authorize the local synthetic deployment")
    parser.add_argument("--config-dir", type=Path)
    args = parser.parse_args()
    try:
        if not (args.apply or args.verify):
            print("Plan: 32 reserved synthetic patients, 48 treatment sheets, and coordinated Scheduling, "
                  "Orders and Laboratory history, subject to existing staff permissions. No connections or writes.")
            return
        if not args.local_demo:
            parser.error("--apply and --verify require --local-demo")
        directory = config_dir(args.config_dir)
        with locked_manifest(directory) as path, connect(directory) as (_, api, profiles):
            api.call("admin", "/api/patients", expected=403)
            api.call(None, "/api/patients", expected=401)
            seed = Seeder(api, path, profiles)
            if args.apply:
                populate(seed)
            verify(seed)
            totals = Counter(entry["group"] for entry in seed.receipts.values() if "response" in entry)
            totals["appointments"] += totals["explicit replacements"]
            totals["susceptibilities"] = sum(len(entry["response"]["susceptibilities"])
                                             for entry in seed.receipts.values()
                                             if entry["group"] == "culture reports" and "response" in entry)
            print("Verified staff accounts: " + ", ".join(username for username, role in ROLES.values()))
            print(json.dumps({"manifest_totals": totals, "new_writes": seed.new,
                              "skipped_sections": sorted(seed.skipped)}, sort_keys=True))
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
