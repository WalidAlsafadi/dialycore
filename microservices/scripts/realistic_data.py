"""Load a realistic synthetic unit into a marked local deployment, through the services' own APIs.

The patients are converted from the database that backend/generate_demo_data.py produces for the original
application, so their names, treatment pattern, medications and results match it. Every record is written by a
named synthetic staff account. Reruns replay the recorded receipts and add nothing.

    python backend/generate_demo_data.py --patients 120 --output <path>/dialycore_demo.db
    python microservices/scripts/realistic_data.py --apply --local-demo --config-dir <dir> --source <path>

Passwords for the staff accounts are generated, and kept only in review-accounts.env inside the private
configuration directory.
"""

import argparse
import json
import secrets
import sqlite3
from collections import Counter, defaultdict
from contextlib import closing
from datetime import date, timedelta
from pathlib import Path
from urllib.parse import urlencode

import demo_guard
from demo_data import ROLES, LocalApi, Seeder, connect, expect, locked_manifest
from full_stack import DEMO_GRANTS, REPORT_GRANTS, config_dir


DATASET = "dialycore-review-unit-v1"
ACCOUNT_FILE = "review-accounts.env"
LEDGER_FILE = demo_guard.SYNTHETIC_ACCOUNTS_FILE
REASON = "Initial unit setup"
LABORATORY = "Unit laboratory"

NURSE = DEMO_GRANTS["demo-nurse"] + REPORT_GRANTS["demo-nurse"] + (
    "patient.lifecycle.read", "patient.clinical.read", "treatment.access.read", "treatment.access.use",
    "treatment.session-events.read", "treatment.session-events.record")
PHYSICIAN = DEMO_GRANTS["demo-physician"] + REPORT_GRANTS["demo-nurse"] + (
    "patient.lifecycle.read", "patient.lifecycle.write", "patient.clinical.read", "patient.clinical.write",
    "treatment.access.read", "treatment.access.approve", "treatment.access.manage",
    "treatment.session-events.read", "scheduling.read")

# key: username, display name, role, job title, department, individual grants
STAFF = {
    "samir": ("samir.haddad", "Dr. Samir Haddad", "PHYSICIAN", "Consultant Nephrologist", "Nephrology", PHYSICIAN),
    "lina": ("lina.khoury", "Dr. Lina Khoury", "PHYSICIAN", "Nephrology Specialist", "Nephrology", PHYSICIAN),
    "rana": ("rana.mansour", "Rana Mansour", "NURSE", "Head Nurse", "Dialysis Unit", NURSE),
    "omar": ("omar.saleh", "Omar Saleh", "NURSE", "Dialysis Nurse", "Dialysis Unit", NURSE),
    "dana": ("dana.najjar", "Dana Najjar", "NURSE", "Dialysis Nurse", "Dialysis Unit", NURSE),
    "hiba": ("hiba.darwish", "Hiba Darwish", "NURSE", "Scheduling Nurse", "Dialysis Unit", NURSE),
    "yousef": ("yousef.barghouti", "Yousef Barghouti", "NURSE", "Laboratory Liaison Nurse", "Laboratory", NURSE),
    "nadia": ("nadia.qasem", "Nadia Qasem", "SYSTEM_ADMIN", "Systems Administrator", "Information Technology",
              ("audit.read",)),
}
SESSION_NURSES = ("rana", "omar", "dana")
DAY_PATTERNS = ((6, 1, 3), (7, 2, 4))  # ISO weekdays: Saturday, Monday, Wednesday and Sunday, Tuesday, Thursday.
PERIOD_HOURS = (6, 10, 14, 18)
ROOMS = (("Hall A", 5), ("Hall B", 5), ("Hall C", 3))
RECURRENCE_START = date(2026, 10, 1)
UNITS = {"HB": "g/dL", "CREAT": "mg/dL", "UREA": "mg/dL", "K": "mmol/L", "CA": "mg/dL", "PO4": "mg/dL",
         "ALB": "g/dL", "PTH": "pg/mL"}
# generic name: dosage form, second strength offered in the catalog, administration route
FORMS = {"Calcium carbonate": ("tablet", 1250, "Oral"), "Calcitriol": ("capsule", 0.5, "Oral"),
         "Amlodipine": ("tablet", 10, "Oral"), "Sevelamer": ("tablet", 400, "Oral"),
         "Folic acid": ("tablet", 1, "Oral"), "Omeprazole": ("capsule", 40, "Oral")}


def private_values(path):
    if not path.is_file():
        return {}
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines() if "=" in line)


def save_private(path, values):
    temporary = path.with_suffix(".tmp")
    temporary.write_text("".join(f"{name}={value}\n" for name, value in sorted(values.items())), encoding="utf-8")
    temporary.replace(path)


class UnitApi(LocalApi):
    """LocalApi that also signs in the named synthetic staff, with their privately stored passwords."""

    def __init__(self, base, directory):
        super().__init__(dict(base.credentials), directory / "review-sessions.json")
        self.usernames = {actor: username for actor, (username, _) in ROLES.items()}
        self.usernames.update({key: entry[0] for key, entry in STAFF.items()})
        self.passwords = directory / ACCOUNT_FILE
        stored = private_values(self.passwords)
        self.credentials.update({key: stored[entry[0]] for key, entry in STAFF.items() if entry[0] in stored})

    def sign_in(self, username, password):
        return self.request("/api/identity/login", method="POST", body={
            "username": username, "password": password, "deviceLabel": "Unit data loader"})

    def login(self, actor):
        status, result = self.sign_in(self.usernames[actor], self.credentials[actor])
        expect(status, 200, f"sign-in for {self.usernames[actor]}")
        self.sessions[actor] = result
        self.opened.append([actor, result["staff"]["sessionId"]])
        self._record()


def provision_staff(api, directory):
    """Create the accounts through the administrator API, replace each temporary password, then grant access."""
    ledger_path = directory / LEDGER_FILE
    ledger = json.loads(ledger_path.read_text(encoding="utf-8")) if ledger_path.is_file() else {}
    existing = {row["username"]: row for row in api.call("admin", "/api/identity/staff")}
    for key, (username, name, role, title, department, grants) in STAFF.items():
        account = existing.get(username)
        if account and username not in ledger:
            raise RuntimeError(f"{username} exists but was not created by this tool. Nothing was changed for it.")
        temporary = None
        if not account:
            ledger.setdefault(username, None)
            ledger_path.write_text(json.dumps(ledger), encoding="utf-8")
            created = api.call("admin", "/api/identity/staff", "POST", {
                "username": username, "displayName": name, "jobTitle": title, "department": department,
                "roles": [role], "reason": REASON}, expected=201)
            account, temporary = created["account"], created["temporaryPassword"]
        ledger[username] = account["staffId"]
        ledger_path.write_text(json.dumps(ledger), encoding="utf-8")
        current = private_values(api.passwords).get(username)
        if temporary or not current or api.sign_in(username, current)[0] != 200:
            if not temporary:
                temporary = api.call("admin", f"/api/identity/staff/{account['staffId']}/password-reset", "POST",
                                     {"reason": REASON})["temporaryPassword"]
            replacement = secrets.token_urlsafe(18)
            status, first = api.sign_in(username, temporary)
            expect(status, 200, f"first sign-in for {username}")
            save_private(api.passwords, {**private_values(api.passwords), username: replacement})
            status, _ = api.request("/api/identity/password", first["accessToken"], "POST", {
                "currentPassword": temporary, "newPassword": replacement, "deviceLabel": "Unit data loader"})
            expect(status, 200, f"password change for {username}")
        api.credentials[key] = private_values(api.passwords)[username]
        for permission in grants:
            if permission not in account["permissions"]:
                api.call("admin", f"/api/identity/staff/{account['staffId']}/permissions/{permission}", "PUT",
                         {"effect": "ALLOW", "reason": REASON})
    profiles = {}
    for key in STAFF:
        api.login(key)
        profiles[key] = api.call(key, "/api/identity/me")
    return profiles


class UnitSeeder(Seeder):
    """Receipts are appended one line at a time, because this dataset has several thousand of them."""

    def __init__(self, api, path, profiles):
        self.journal_path = path
        self.api, self.path, self.profiles = api, path, profiles
        self.dataset = DATASET
        self.actors = {actor: profile["staffId"] for actor, profile in profiles.items()}
        self.receipts = {}
        self.new = Counter()
        self.skipped = set()
        if path.is_file():
            for line in path.read_text(encoding="utf-8").splitlines():
                name, entry = json.loads(line)
                if name == "@staff" and entry != self.actors:
                    raise RuntimeError("The seed journal belongs to a different Identity dataset.")
                if name != "@staff":
                    self.receipts[name] = entry
        else:
            self.append("@staff", self.actors)

    def append(self, name, entry):
        with self.path.open("a", encoding="utf-8") as handle:
            handle.write(json.dumps([name, entry], ensure_ascii=False) + "\n")

    def save(self, name=None):
        self.append(name, self.receipts[name])


def rows(connection, query, *values):
    return [dict(row) for row in connection.execute(query, values)]


def read_source(path, count):
    """Read the original synthetic database without changing it."""
    with closing(sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)) as connection:
        connection.row_factory = sqlite3.Row
        patients = rows(connection, "SELECT * FROM patient_data ORDER BY file_number LIMIT ?", count)
        for patient in patients:
            for name, table, order in (
                    ("sessions", "dialysis_sessions", "session_date DESC, session_id"),
                    ("medications", "patient_medications", "medication_id"),
                    ("labs", "lab_investigations", "date DESC, investigation_code"),
                    ("cultures", "cultures", "date"), ("access", "iv_access", "date"),
                    ("weights", "dry_weight", "recorded_date"), ("schedule", "hd_schedule", "day_of_week"),
                    ("orders", "hd_sessions", "session_date DESC"), ("serology", "viral_serology", "date DESC")):
                patient[name] = rows(connection, f"SELECT * FROM {table} WHERE patient_id = ? ORDER BY {order}",
                                     patient["patient_id"])
    if len(patients) < count:
        raise RuntimeError(f"The source database holds only {len(patients)} patients.")
    return patients


def at(day, hour, minute=0):
    return f"{day}T{hour:02}:{minute:02}:00Z"


def pattern_dates(pattern, first, last):
    day = first
    while day <= last:
        if day.isoweekday() in pattern:
            yield day
        day += timedelta(days=1)


def lifecycle_for(index, patient):
    if patient["status"] == "Transferred":
        return "TRANSFERRED"
    if patient["status"] == "Passed Away":
        return "DECEASED"
    return {7: "TEMPORARILY_INACTIVE", 33: "TEMPORARILY_INACTIVE", 48: "DIALYSIS_DISCONTINUED"}.get(index)


def register(seed, index, source):
    body = {
        "firstName": source["first_name_ar"], "middleName": source["middle_name_ar"],
        "lastName": source["last_name_ar"], "dateOfBirth": source["date_of_birth"],
        "gender": "FEMALE" if source["gender"] == "F" else "MALE", "bloodGroup": source["blood_group"],
        "hospitalPatientNumber": f"DC-{500001 + index:06d}", "governmentId": f"ZZ-{50000001 + index:08d}",
    }

    def recover():
        found = seed.api.call("rana", "/api/patients?" + urlencode({"search": body["hospitalPatientNumber"]}))
        for patient in found:
            if any(patient.get(field) != value for field, value in body.items()):
                raise RuntimeError("A reserved synthetic patient number belongs to a different record.")
            return patient
        return None

    return seed.write(f"p{index}", "patients", "/api/patients", body, "rana", keyed=False, recover=recover)


def clinical_history(seed, index, source, patient, physician):
    prefix, path = f"p{index}", f"/api/patients/{patient['patientId']}"
    cause = source["orders"][0]["cause_of_hd"] if source["orders"] else "Chronic kidney disease"
    started = source["orders"][0]["date_of_hd"] if source["orders"] else "2025-01-01"
    conditions = [("End-stage kidney disease on haemodialysis", started, "Active"), (cause, None, "Active")]
    if index % 3 == 0:
        conditions.append(("Type 2 diabetes mellitus", "2014-03-01", "Active"))
    if index % 3 != 2:
        conditions.append(("Hypertension", "2016-06-01", "Controlled" if index % 2 else "Active"))
    for number, (name, diagnosed, status) in enumerate(conditions):
        seed.write(f"{prefix}/condition{number}", "medical conditions", path + "/medical-conditions",
                   {"conditionName": name, "diagnosisDate": diagnosed, "status": status}, physician)
    relative = ("Spouse", "Son", "Daughter", "Sibling")[index % 4]
    seed.write(f"{prefix}/contact", "emergency contacts", path + "/emergency-contact", {
        "contactName": f"{source['middle_name_ar']} {source['last_name_ar']}", "relationship": relative,
        "phoneNumber": f"+000 000 {index:04d}"}, physician)
    if source["access"] and "Fistula" in source["access"][-1]["access_type"]:
        seed.write(f"{prefix}/surgery", "surgery history", path + "/surgery-history", {
            "procedureName": "Arteriovenous fistula creation", "procedureDate": source["access"][-1]["date"],
            "hospital": "Referring hospital"}, physician)
    elif index % 6 == 1:
        seed.write(f"{prefix}/surgery", "surgery history", path + "/surgery-history", {
            "procedureName": "Appendectomy", "procedureDate": "2012-05-14", "hospital": "Referring hospital"},
            physician)
    if index % 5 == 0:
        substance, reaction, severity = (("Penicillin", "Skin rash", "Moderate"), ("Iodinated contrast", "Urticaria",
                                         "Mild"), ("Sulfonamides", "Itching", "Mild"))[index // 5 % 3]
        seed.write(f"{prefix}/allergy", "allergies", path + "/allergies",
                   {"substance": substance, "reaction": reaction, "severity": severity}, physician)
    elif index % 5 in (1, 2):
        seed.transition(f"{prefix}/no-allergy", "allergy declarations", path + "/allergy-status",
                        {"status": "NO_KNOWN_ALLERGIES"}, "allergyStatus", "NO_KNOWN_ALLERGIES", physician)
    # The remaining patients keep the allergy status UNKNOWN, which is different from having none.


def vascular_access(seed, index, source, patient, physician):
    current = None
    records = source["access"]
    for number, record in enumerate(records):
        is_last = number == len(records) - 1
        created = seed.write(f"p{index}/access{number}", "vascular accesses", "/api/vascular-accesses", {
            "patientId": patient["patientId"], "accessType": record["access_type"], "site": record["site"],
            "side": record["side"], "establishedDate": record["date"], "isPrimary": is_last}, physician)
        if is_last:
            current = created["accessId"]
        else:
            path = f"/api/vascular-accesses/{created['accessId']}"
            ended = records[number + 1]["date"]
            seed.transition(f"p{index}/access{number}/end", "ended vascular accesses", path + "/end",
                            {"endedDate": ended}, "endedDate", ended, physician, "PUT", path)
    return current


def prescription(seed, name, patient, settings, physician, parent=None, issue=True):
    body = {"patientId": patient, "settings": settings}
    if parent:
        body["prescriptionId"] = parent
    version = seed.write(name, "prescription versions", "/api/prescriptions", body, physician)
    if issue:
        path = "/api/prescriptions/" + version["versionId"]
        seed.transition(name + "/issue", "prescription issues", path + "/issue", {}, "status", "ISSUED",
                        physician, "POST", path)
    return version


def acknowledge(seed, name, version, nurse):
    seed.write(f"{name}/ack-{nurse}", "nurse acknowledgments",
               f"/api/prescriptions/{version['versionId']}/acknowledgments", {}, nurse,
               expected=200, keyed=False, recover=lambda: None)


def measurements(row, note, dry_weight):
    """The service requires the target weight to be the prescribed dry weight; the fluid gain stays as recorded."""
    return {
        "heparinType": row["heparin_type"], "anticoagulantDose": row["anticoagulant_dose"],
        "accessSite": row["access_site"], "needleSize": row["needle_size"],
        "weightBeforeKg": round(dry_weight + row["weight_before_kg"] - row["target_weight_kg"], 1),
        "targetWeightKg": dry_weight,
        "bpBeforeSys": row["bp_before_sys"], "bpBeforeDia": row["bp_before_dia"],
        "bloodFlowMlMin": row["blood_flow_ml_min"], "venPressure": row["ven_pressure"], "tmp": row["tmp"],
        "anticoagulationUsed": bool(row["anticoagulation_used"]), "erythropoietin": bool(row["erythropoietin"]),
        "venofer": bool(row["venofer"]), "notes": note,
    }


def session_note(row):
    text = row["notes"] or ""
    if "hypotension" in text:
        return "Transient hypotension during the session, resolved.", ("Hypotension", "Moderate",
                "Ultrafiltration paused", "Ultrafiltration paused and a saline bolus given.")
    if "cramps" in text:
        return "Muscle cramps during the session, resolved.", ("Muscle cramps", "Mild", "Positioning and stretching",
                "Leg stretched and ultrafiltration rate reduced.")
    return "Session completed without recorded complications.", None


def treatment(seed, name, patient, day, hour, row, version, occurrence, access, nurse, ending):
    """Record one session up to the given ending: signed, early, unsigned, running or draft."""
    body = {"patientId": patient}
    if occurrence:
        body["scheduleOccurrenceId"] = occurrence
    if access:
        body["vascularAccessId"] = access
    draft = seed.write(name, "treatment sheets", "/api/treatment-sheets", body, nurse)
    if ending == "draft":
        return draft
    path = "/api/treatment-sheets/" + draft["sessionId"]
    note, event = session_note(row)
    start = {"revision": 0, "state": "IN_PROGRESS", "startedAt": at(day, hour, 30),
             "prescriptionVersionId": version["versionId"], "measurements": measurements(row, note, version["settings"]["dryWeightKg"])}
    started = seed.transition(name + "/start", "treatment starts", path, start, "state", "IN_PROGRESS", nurse, "PUT")
    if event:
        complication = seed.write(name + "/complication", "complications", path + "/complications", {
            "complicationType": event[0], "severity": event[1], "occurredAt": at(day, hour + 1, 45),
            "outcome": "Resolved before the end of the session"}, nurse)
        seed.write(name + "/intervention", "interventions", path + "/interventions", {
            "complicationId": complication["complicationId"], "interventionType": event[2],
            "description": event[3], "performedAt": at(day, hour + 1, 55),
            "patientResponse": "Symptoms settled"}, nurse)
    if ending == "running":
        return started
    finished = seed.receipts.get(name + "/finish")
    revision = (finished["signature"][3]["revision"] if finished
                else seed.api.call(nurse, path)["revision"] if event else started["revision"])
    early = ending == "early"
    minutes = int(float(row["duration_hours"]) * 60)
    end_hour, end_minute = divmod(hour * 60 + 30 + (150 if early else minutes), 60)
    after = version["settings"]["dryWeightKg"] + row["weight_after_kg"] - row["target_weight_kg"]
    values = {**start["measurements"], "weightAfterKg": round(after, 1), "bpAfterSys": row["bp_after_sys"],
              "bpAfterDia": row["bp_after_dia"], "ufr": row["ufr"]}
    finish = {"revision": revision, "state": "TERMINATED_EARLY" if early else "COMPLETED",
              "startedAt": start["startedAt"], "endedAt": at(day, end_hour % 24, end_minute), "measurements": values}
    if early:
        finish["terminationReason"] = "Patient requested to stop the session early"
    saved = seed.transition(name + "/finish", "finished treatments", path, finish, "state", finish["state"],
                            nurse, "PUT")
    if ending == "unsigned":
        return saved

    def recover():
        current = seed.api.call(nurse, path)
        return current if current.get("signedAt") else None

    return seed.write(name + "/sign", "signatures", path + "/sign", {"revision": saved["revision"]}, nurse,
                      expected=200, keyed=False, recover=recover)


def catalog(seed, sources):
    names = sorted({row["drug_name"] for source in sources for row in source["medications"]})
    variants = {}

    def activate(name, collection, identifier, field, search):
        def recover():
            found = seed.api.call("samir", collection + "?" + urlencode({"search": search, "includeInactive": "true"}))
            return next((row for row in found if row[field] == identifier and row["active"]), None)

        seed.write(name + "/activate", "catalog activations", f"{collection}/{identifier}/activation",
                   {"active": True}, "samir", expected=200, keyed=False, recover=recover)

    for generic in names:
        dose = next(row["dose"] for source in sources for row in source["medications"] if row["drug_name"] == generic)
        value, unit = dose.split(" ", 1)
        form, second, _ = FORMS.get(generic, ("tablet", None, "Oral"))
        product = seed.write(f"drug/{generic}", "medications", "/api/medications",
                             {"genericName": generic, "description": "Unit formulary"}, "rana")
        activate(f"drug/{generic}", "/api/medications", product["medicationId"], "medicationId", generic)
        for strength in [float(value)] + ([second] if second else []):
            name = f"drug/{generic}/{strength:g}"
            variant = seed.write(name, "variants", f"/api/medications/{product['medicationId']}/variants",
                                 {"strengthValue": strength, "strengthUnit": unit, "dosageForm": form}, "rana")
            activate(name, "/api/medications/variants", variant["variantId"], "variantId", generic)
            variants.setdefault(generic, []).append(variant["variantId"])
    return variants


def medications(seed, index, source, patient, variants, physician):
    prefix, orders = f"p{index}", []
    for number, row in enumerate(source["medications"][:4]):
        value, unit = row["dose"].split(" ", 1)
        body = {"patientId": patient, "variantId": variants[row["drug_name"]][0], "prescribedDose": float(value),
                "doseUnit": unit, "administrationRoute": FORMS.get(row["drug_name"], (0, 0, "Oral"))[2],
                "frequency": row["frequency"], "datePrescribed": row["date_written"], "durationDays": 90}
        orders.append((row, body, seed.write(f"{prefix}/drug{number}", "medication orders", "/api/medication-orders",
                                            body, physician)))
    if not orders:
        return
    row, body, first = orders[0]
    path = f"/api/medication-orders/{first['orderId']}"
    if index % 7 == 3:
        seed.transition(f"{prefix}/drug-stop", "medication discontinuations", path + "/discontinue",
                        {"reason": "Course completed"}, "courseStatus", "DISCONTINUED", physician, "POST", path)
    elif index % 7 == 5 and len(variants[row["drug_name"]]) > 1:
        replacement = seed.write(f"{prefix}/drug-replacement", "medication orders", "/api/medication-orders",
                                 {**body, "variantId": variants[row["drug_name"]][1],
                                  "datePrescribed": "2026-12-14"}, physician)
        seed.write(f"{prefix}/substitution", "substitutions", path + "/substitutions", {
            "replacementOrderId": replacement["orderId"], "reason": "Different strength available"}, physician,
            expected=201)


def laboratory(seed, index, source, patient, sheet, physician):
    prefix = f"p{index}"
    months = sorted({row["date"] for row in source["labs"]}, reverse=True)[:3]
    for row in [row for row in source["labs"] if row["date"] in months]:
        name = f"{prefix}/lab/{row['investigation_code']}/{row['date']}"
        collected = date.fromisoformat(row["date"])
        investigation = seed.write(name, "investigations", "/api/lab-investigations", {
            "patientId": patient, "testCode": row["investigation_code"], "testName": row["investigation_name"],
            "specimen": "Blood", "laboratoryName": LABORATORY, "collectedAt": at(collected, 6)}, "yousef")
        path = f"/api/lab-investigations/{investigation['investigationId']}/results"
        result = {"numericResult": float(row["result"]), "unit": UNITS[row["investigation_code"]],
                  "resultStatus": "FINAL", "reportedAt": at(collected, 12)}
        version = seed.write(name + "/result", "investigation results", path, result, "yousef")
        if index % 9 == 0 and row["investigation_code"] == "HB" and row["date"] == months[0]:
            seed.write(name + "/correction", "investigation results", f"{path}/{version['versionId']}/corrections", {
                "result": {**result, "numericResult": round(float(row["result"]) + 0.3, 1),
                           "reportedAt": at(collected, 15)},
                "correctionReason": "Analyser value transcribed incorrectly"}, physician)
    if source["serology"]:
        row = source["serology"][0]
        collected = date.fromisoformat(row["date"])
        for marker, column in (("HBsAg", "hbv_status"), ("anti-HCV", "hcv_status"), ("HIV", "hiv_status")):
            name = f"{prefix}/serology/{marker}"
            record = seed.write(name, "serology records", "/api/viral-serologies", {
                "patientId": patient, "testMarker": marker, "laboratoryName": LABORATORY,
                "collectedAt": at(collected, 6)}, "yousef")
            path = f"/api/viral-serologies/{record['serologyId']}/results"
            value = {"result": row[column].upper(), "reportedAt": at(collected, 13)}
            if index % 11 == 4 and marker == "anti-HCV":
                first = seed.write(name + "/result", "serology results", path,
                                   {**value, "result": "UNKNOWN"}, "yousef")
                seed.write(name + "/correction", "serology results", f"{path}/{first['versionId']}/corrections", {
                    "result": {**value, "reportedAt": at(collected, 16)},
                    "correctionReason": "Confirmatory result received"}, physician)
            else:
                seed.write(name + "/result", "serology results", path, value, "yousef")
    for number, row in enumerate(source["cultures"]):
        collected = date.fromisoformat(row["date"])
        positive = row["result"] != "No growth"
        name = f"{prefix}/culture{number}"
        culture = seed.write(name, "cultures", "/api/lab-cultures", {
            "patientId": patient, "sessionId": sheet, "specimen": row["specimen"], "laboratoryName": LABORATORY,
            "collectedAt": at(collected, 8)}, "yousef")
        path = f"/api/lab-cultures/{culture['cultureId']}/reports"
        first = seed.write(name + "/report", "culture reports", path, {
            "reportStatus": "PRELIMINARY", "cultureResult": "Incubation in progress",
            "reportedAt": at(collected, 18), "susceptibilities": []}, "yousef")
        seed.write(name + "/final", "culture reports", f"{path}/{first['report']['versionId']}/corrections", {
            "report": {"reportStatus": "FINAL",
                       "cultureResult": "Growth detected" if positive else "No growth after 5 days",
                       "organism": "Staphylococcus epidermidis" if positive else None,
                       "reportedAt": at(collected + timedelta(days=5), 11),
                       "susceptibilities": [
                           {"antimicrobialName": "Vancomycin", "interpretation": "S"},
                           {"antimicrobialName": "Oxacillin", "interpretation": "R"},
                       ] if positive else []},
            "correctionReason": "Final report"}, physician)


def scheduling_setup(seed, anchor):
    rooms = [seed.write(f"room/{name}", "rooms", "/api/schedule-rooms",
                        {"roomName": name, "machineCapacity": capacity}, "hiba")["roomId"] for name, capacity in ROOMS]
    seed.write("room/override", "capacity overrides", f"/api/schedule-rooms/{rooms[0]}/capacity-overrides", {
        "effectiveDate": str(anchor + timedelta(days=16)), "period": "PERIOD-2", "availableMachines": 4,
        "reason": "Planned machine maintenance"}, "hiba")
    return rooms


def seat(position):
    """Spread patients over the rooms and periods without exceeding any room's capacity."""
    places = [(room, period) for period in range(4) for room, (_, size) in enumerate(ROOMS) for _ in range(size)]
    # Stepping by a number coprime with 52 fills all four periods evenly instead of the first one first.
    return places[(position * 15) % len(places)]


def patient_record(seed, index, source, rooms, variants, anchor, position):
    patient = register(seed, index, source)
    identifier, prefix = patient["patientId"], f"p{index}"
    physician = ("samir", "lina")[index % 2]
    nurse = SESSION_NURSES[index % len(SESSION_NURSES)]
    final_status = lifecycle_for(index, source)
    clinical_history(seed, index, source, patient, physician)
    access = vascular_access(seed, index, source, patient, physician)

    pattern = DAY_PATTERNS[index % 2]
    room_index, period = seat(position)
    hour = PERIOD_HOURS[period]
    duration = source["orders"][0]["ordered_hours"] if source["orders"] else 4
    slots = {}
    if final_status is None:
        recurring = seed.write(prefix + "/weekly", "recurring schedules", "/api/recurring-schedules", {
            "patientId": identifier, "effectiveFrom": str(RECURRENCE_START), "slots": [
                {"roomId": rooms[room_index], "dayOfWeek": day, "period": f"PERIOD-{period + 1}",
                 "plannedDurationHours": duration} for day in pattern]}, "hiba")
        slots = {row["dayOfWeek"]: row["slotId"] for row in recurring["slots"]}

    weight = source["weights"][-1]["weight_kg"] if source["weights"] else 70
    settings = {"dryWeightKg": round(weight + 0.5, 1), "orderedDurationHours": duration, "frequencyPerWeek": 3,
                "bloodFlowMlMin": 300, "dialysateFlowMlMin": 500, "dialyzerType": "High-flux 1.7 m2",
                "anticoagulationPlan": "Unfractionated heparin at session start",
                "notes": "Review dry weight monthly."}
    first = prescription(seed, prefix + "/rx1", identifier, settings, physician)
    acknowledge(seed, prefix + "/rx1", first, nurse)

    # Three spaced sessions from October and November, then every session of the last two weeks.
    recent = list(pattern_dates(pattern, anchor - timedelta(days=13), anchor - timedelta(days=1)))
    older = list(pattern_dates(pattern, RECURRENCE_START, anchor - timedelta(days=14)))
    older = [older[len(older) * step // 4] for step in (1, 2, 3)]
    days = older + recent
    if final_status:
        days = older
    version, last_sheet = first, None
    for number, day in enumerate(days):
        if number == len(older):
            settings = {**settings, "dryWeightKg": round(weight, 1), "bloodFlowMlMin": 325}
            version = prescription(seed, prefix + "/rx2", identifier, settings, physician, first["prescriptionId"])
            acknowledge(seed, prefix + "/rx2", version, nurse)
            if index % 4 == 0:
                acknowledge(seed, prefix + "/rx2", version, "rana" if nurse != "rana" else "omar")
        name = f"{prefix}/{day}"
        row = source["sessions"][number % len(source["sessions"])]
        occurrence = None
        if slots:
            occurrence = seed.write(name + "/slot", "appointments", "/api/schedule-occurrences",
                                    {"slotId": slots[day.isoweekday()], "appointmentDate": str(day)},
                                    "hiba")["occurrenceId"]
        newest = number == len(days) - 1
        missed = slots and not newest and (index * 7 + number) % 23 == 0
        cancelled = slots and not newest and (index * 5 + number) % 61 == 7
        if missed or cancelled:
            status = "MISSED" if missed else "CANCELLED"
            seed.write(name + "/outcome", "appointment outcomes", f"/api/schedule-occurrences/{occurrence}/status",
                       {"status": status, "reason": "Patient did not attend" if missed
                        else "Cancelled by the patient in advance"}, "hiba", "PATCH", 200)
            continue
        ending = "signed"
        if (index * 3 + number) % 41 == 5:
            ending = "early"
        if newest and not final_status:
            ending = {4: "unsigned", 11: "unsigned", 19: "unsigned", 14: "running", 22: "draft"}.get(index, ending)
        sheet = treatment(seed, name, identifier, day, hour, row, version, occurrence, access, nurse, ending)
        last_sheet = sheet["sessionId"]

    if slots:
        upcoming = list(pattern_dates(pattern, anchor + timedelta(days=1), anchor + timedelta(days=15)))
        for number, day in enumerate(upcoming):
            booked = seed.write(f"{prefix}/{day}/slot", "appointments", "/api/schedule-occurrences",
                                {"slotId": slots[day.isoweekday()], "appointmentDate": str(day)}, "hiba")
            if index % 17 == 2 and number == 1:
                # Friday is outside both weekly patterns, so the replacement never collides with a regular slot.
                friday = day + timedelta(days=(5 - day.isoweekday()) % 7)
                seed.write(prefix + "/reschedule", "rescheduled appointments", "/api/schedule-exceptions", {
                    "occurrenceId": booked["occurrenceId"], "roomId": rooms[room_index],
                    "appointmentDate": str(friday), "period": f"PERIOD-{period + 1}",
                    "reason": "Patient asked to move this session"}, "hiba")

    if index % 13 == 6:
        prescription(seed, prefix + "/rx-draft", identifier, {**settings, "orderedDurationHours": 4.5},
                     physician, first["prescriptionId"], issue=False)
    elif index % 13 == 9 and not final_status:
        newer = prescription(seed, prefix + "/rx3", identifier, {**settings, "dialysateFlowMlMin": 600},
                             physician, first["prescriptionId"])
        version = newer  # Issued today and not yet acknowledged by any nurse.
    medications(seed, index, source, identifier, variants, physician)
    laboratory(seed, index, source, identifier, last_sheet, physician)

    if final_status:
        if final_status != "TEMPORARILY_INACTIVE":
            path = f"/api/prescriptions/{version['versionId']}"
            seed.transition(prefix + "/rx-stop", "discontinued prescriptions", path + "/discontinue", {},
                            "status", "DISCONTINUED", physician, "POST", path)
        reasons = {"TRANSFERRED": "Care transferred to another dialysis unit", "DECEASED": "Death recorded",
                   "TEMPORARILY_INACTIVE": "Admitted to another ward; dialysis paused here",
                   "DIALYSIS_DISCONTINUED": "Functioning kidney transplant"}
        body = {"status": final_status, "reason": reasons[final_status]}
        if final_status == "DIALYSIS_DISCONTINUED":
            body["discontinuationReason"] = "KIDNEY_TRANSPLANTATION"
        seed.transition(prefix + "/lifecycle", "lifecycle changes",
                        f"/api/patients/{identifier}/status", body, "status", final_status, physician)


def populate(seed, sources, anchor):
    stored = seed.receipts.get("@anchor")
    if stored and stored["response"] != str(anchor):
        raise RuntimeError(f"This journal was built with --anchor {stored['response']}.")
    if not stored:
        seed.receipts["@anchor"] = {"response": str(anchor), "group": "settings"}
        seed.save("@anchor")
    variants = catalog(seed, sources)
    rooms = scheduling_setup(seed, anchor)
    positions = defaultdict(int)
    for index, source in enumerate(sources):
        position = 0
        if lifecycle_for(index, source) is None:
            position = positions[index % 2]
            positions[index % 2] += 1
        print(f"Patient {index + 1}/{len(sources)}", flush=True)
        patient_record(seed, index, source, rooms, variants, anchor, position)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--local-demo", action="store_true", help="Authorize writing to the local synthetic stack")
    parser.add_argument("--config-dir", type=Path)
    parser.add_argument("--source", type=Path, help="Database written by backend/generate_demo_data.py")
    parser.add_argument("--patients", type=int, default=60)
    parser.add_argument("--anchor", type=date.fromisoformat, default=date(2026, 12, 25),
                        help="The day treated as today")
    args = parser.parse_args()
    if not args.apply:
        print(f"Plan: {args.patients} synthetic patients and {len(STAFF)} named staff accounts. No writes.")
        return
    if not args.local_demo or not args.source:
        parser.error("--apply requires --local-demo and --source")
    if not 1 <= args.patients <= 100:
        parser.error("--patients must be between 1 and 100")
    try:
        directory = config_dir(args.config_dir)
        sources = read_source(args.source.resolve(), args.patients)
        with locked_manifest(directory), connect(directory) as (_, base, _profiles):
            api = UnitApi(base, directory)
            try:
                api.login("admin")
                profiles = provision_staff(api, directory)
                profiles["admin"] = api.sessions["admin"]["staff"]
                seed = UnitSeeder(api, directory / f"{DATASET}.jsonl", profiles)
                populate(seed, sources, args.anchor)
                totals = Counter(entry["group"] for name, entry in seed.receipts.items()
                                 if "response" in entry and name != "@anchor")
                print(json.dumps({"totals": totals, "new_writes": seed.new, "staff_accounts": len(STAFF)},
                                 sort_keys=True))
            finally:
                api.close()
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
