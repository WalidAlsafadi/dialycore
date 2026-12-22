"""Verify Treatment audit delivery in the isolated Linux CI stack."""

import base64
import hashlib
import json
import os
import ssl
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from time import monotonic, sleep
from uuid import UUID, uuid4

from orders_demo import new_patient
from scheduling_demo import sql as prior_sql, write
from staff_demo import GATEWAY, ROOT, SHEETS, call, check, login

PATH = "/internal/audit/events"
ISSUER = "https://identity-service:8443/internal/workload-token"
AUDIT = "https://audit-service:8446" + PATH
TREATMENT = "dialycore_treatment"
CENTRAL = "dialycore_audit"


def command(*args, data=None):
    files = ("compose.yml", "compose.staff.yml", "compose.orders.yml", "compose.scheduling.yml",
             "compose.workload.yml", "compose.audit.yml")
    flags = [part for file in files for part in ("-f", str(ROOT / file))]
    try:
        result = subprocess.run(["docker", "compose", *flags, "-p", os.environ["ORDERS_COMPOSE_PROJECT"], *args],
                                input=data, capture_output=True, text=True, timeout=300)
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"Audit fixture Compose operation timed out ({args[0]})") from None
    check(result.returncode == 0, f"Audit fixture Compose operation failed ({args[0]})")
    return result.stdout.strip()


def query(service, database, statement):
    return command("exec", "-T", service, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", database,
                   "-d", database, "-Atc", statement)


def central(statement):
    return query("audit-db", CENTRAL, statement)


def local(statement):
    return query("treatment-db", TREATMENT, statement)


def enroll():
    cert = Path(os.environ["WORKLOAD_PKI_DIR"], "treatment-audit.crt").read_text()
    thumbprint = base64.urlsafe_b64encode(hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert)).digest()).decode().rstrip("=")
    prior_sql("identity-db", "dialycore_identity", f"""
        INSERT INTO workload_credential (certificate_thumbprint, workload_id, purpose)
        VALUES ('{thumbprint}', 'treatment-service', 'AUDIT')
        """)
    return thumbprint


def internal(url, token=None, body=None, certificate="treatment-audit"):
    args = ["exec", "-T", "treatment-service", "curl", "-sS", "--max-time", "10",
            "--cacert", "/run/secrets/workload-ca", "--request", "POST", "-w", "\n%{http_code}", url]
    if certificate:
        args.extend(("--cert", f"/run/secrets/{certificate}-crt", "--key", f"/run/secrets/{certificate}-key"))
    if token:
        args.extend(("--header", "Authorization: Bearer " + token))
    if body is not None:
        args.extend(("--header", "Content-Type: application/json", "--data-binary", "@-"))
    payload, _, status = command(*args, data=json.dumps(body) if body is not None else None).rpartition("\n")
    return payload, int(status)


def wait_for(condition, message, seconds=120):
    deadline = monotonic() + seconds
    while monotonic() < deadline:
        if condition():
            return
        sleep(1)
    raise RuntimeError(message)


def verify_ingestion(nurse):
    call(GATEWAY + PATH, method="POST", token=nurse, expected=404)
    call(GATEWAY + "/internal/workload-token/audit", method="POST", expected=404)
    check(internal(ISSUER + "/audit", certificate="workload-treatment")[1] == 401,
          "The Scheduling credential could issue an audit token")
    check(internal(ISSUER)[1] == 401 and internal(ISSUER + "/attendance")[1] == 401,
          "The audit credential acquired Scheduling scopes")
    payload, status = internal(ISSUER + "/audit")
    check(status == 200, f"Audit credential issuance returned {status}")
    token = json.loads(payload)["accessToken"]
    event, session = str(uuid4()), str(uuid4())
    body = {"eventId": event, "sourceService": "treatment-service", "action": "SHEET_SIGNED",
            "actorUserId": str(uuid4()), "patientId": str(uuid4()), "entityId": session, "correlationId": str(uuid4()),
            "occurredAt": datetime.now(timezone.utc).isoformat(), "sessionId": session, "revision": 3}
    check(internal(AUDIT, body=body)[1] == 401 and internal(AUDIT, nurse, body)[1] == 401
          and internal(AUDIT, token, body, certificate=None)[1] == 401
          and internal(AUDIT, token, body, certificate="workload-treatment")[1] == 401,
          "Audit accepted missing authentication, a staff token, or the wrong certificate")
    check(internal(AUDIT, token, {**body, "sourceService": "patient-service"})[1] == 403,
          "A workload could spoof another source")
    check(internal(AUDIT, token, {**body, "metadata": {"note": "Synthetic clinical note"}})[1] == 400,
          "Audit accepted non-allowlisted metadata")
    check(internal(AUDIT, token, {**body, "reason": "Synthetic clinical note"})[1] == 400,
          "Audit accepted arbitrary clinical text")
    receipt, status = internal(AUDIT, token, body)
    check(status == 201 and json.loads(receipt) == {"eventId": event}, f"Audit ingestion returned {status}")
    receipt, status = internal(AUDIT, token, body)
    check(status == 200 and json.loads(receipt) == {"eventId": event}, "Identical retry was not acknowledged")
    check(internal(AUDIT, token, {**body, "revision": 4})[1] == 409, "Conflicting duplicate was accepted")
    check(central(f"""
        SELECT count(*), bool_and(actor_name_snapshot IS NULL AND reason IS NULL
            AND metadata = jsonb_build_object('sessionId', '{session}', 'revision', 3)
            AND occurred_at <= received_at AND received_at = created_at)
        FROM audit_event WHERE event_id = '{event}' AND source_service = 'treatment-service'
        """) == "1|t", "Identical or conflicting retries modified the central event")
    return body


def create_audited_sheet(nurse, patient):
    sheet = UUID(write(SHEETS, {"patientId": str(patient)}, nurse)["sessionId"])
    event = UUID(local(f"SELECT event_id FROM treatment_audit_outbox WHERE session_id = '{sheet}' AND action = 'SHEET_CREATED'"))
    return sheet, event


def published(event):
    return local(f"SELECT published_at IS NOT NULL FROM treatment_audit_outbox WHERE event_id = '{event}'") == "t"


def treatment_route_ready(sheet, token):
    try:
        return call(SHEETS + f"/{sheet}", token=token)["sessionId"] == str(sheet)
    except RuntimeError as failure:
        if "returned 503, expected 200" not in str(failure):
            raise
        return False


def verify_recovery(nurse, patient, actor):
    attendance = local("SELECT count(*) FROM treatment_attendance_delivery WHERE status = 'DELIVERED'")
    check(int(attendance) > 0, "The prior attendance scenario did not leave a delivered event")
    command("stop", "audit-service")
    sheet, event = create_audited_sheet(nurse, patient)
    wait_for(lambda: local(f"SELECT attempts > 0 FROM treatment_audit_outbox WHERE event_id = '{event}'") == "t",
             "The worker did not attempt delivery during Audit downtime")
    check(not published(event) and call(SHEETS + f"/{sheet}", token=nurse)["state"] == "DRAFT",
          "Audit downtime lost a committed sheet or marked its event published")
    command("start", "audit-service")
    wait_for(lambda: published(event), "Pending Treatment event did not recover after Audit returned")
    evidence = f"""
        SELECT count(*), bool_and(actor_user_id = '{actor}' AND patient_id = '{patient}'
            AND entity_id = '{sheet}' AND action = 'SHEET_CREATED')
        FROM audit_event WHERE event_id = '{event}'
        """
    check(central(evidence) == "1|t", "Audit did not preserve the Treatment event identity")

    # Restore the state of a worker that received the central acknowledgment and stopped before publication.
    command("stop", "treatment-service")
    local(f"""
        UPDATE treatment_audit_outbox SET published_at = NULL, lease_id = gen_random_uuid(),
            lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
        WHERE event_id = '{event}';
        """)
    command("up", "-d", "--no-deps", "--scale", "treatment-service=2", "--wait", "--wait-timeout", "120", "treatment-service")
    check(len(command("ps", "-q", "treatment-service").splitlines()) == 2, "Two Treatment workers were not running")
    wait_for(lambda: published(event), "Restarted workers did not recover the expired lease")
    check(central(evidence) == "1|t", "Expired lease produced duplicate central records")
    wait_for(lambda: treatment_route_ready(sheet, nurse), "Gateway did not discover the restarted Treatment replicas")
    events = [create_audited_sheet(nurse, patient)[1] for _ in range(4)]
    wait_for(lambda: all(published(item) for item in events), "Concurrent workers left unpublished events")
    for item in events:
        check(central(f"SELECT count(*) FROM audit_event WHERE event_id = '{item}'") == "1",
              "Concurrent workers duplicated a central event")

    # Exercise exhausted-worker recovery without waiting through the entire backoff window.
    command("stop", "audit-service")
    _, failed = create_audited_sheet(nurse, patient)
    local(f"""
        UPDATE treatment_audit_outbox SET attempts = 8, lease_id = gen_random_uuid(),
            lease_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
        WHERE event_id = '{failed}';
        """)
    wait_for(lambda: local(f"""
        SELECT failed_at IS NOT NULL AND last_error = 'RETRY_LIMIT' AND published_at IS NULL
        FROM treatment_audit_outbox WHERE event_id = '{failed}'
        """) == "t", "An expired final lease was not visible as failed")
    command("start", "audit-service")
    local(f"""
        UPDATE treatment_audit_outbox SET failed_at = NULL, attempts = 0, next_attempt_at = CURRENT_TIMESTAMP,
            last_error = NULL, lease_id = NULL, lease_until = NULL
        WHERE event_id = '{failed}' AND failed_at IS NOT NULL AND published_at IS NULL;
        """)
    wait_for(lambda: published(failed), "Requeued event failed to recover")
    check(central(f"SELECT count(*) FROM audit_event WHERE event_id = '{failed}'") == "1"
          and local("SELECT count(*) FROM treatment_attendance_delivery WHERE status = 'DELIVERED'") == attendance,
          "Replay affected central uniqueness or changed prior attendance delivery")


def main():
    check(os.environ.get("GITHUB_ACTIONS") == "true", "Audit verification requires disposable CI databases")
    if sys.argv[1:] == ["--enroll"]:
        enroll()
        return
    staff = login("NURSE")
    nurse, actor = staff["accessToken"], UUID(staff["staff"]["staffId"])
    body = verify_ingestion(nurse)
    verify_recovery(nurse, new_patient(nurse), actor)
    check(central("""
        SELECT current_database(), to_regclass('public.dialysis_sessions') IS NULL,
            to_regclass('public.patients') IS NULL, to_regclass('public.treatment_audit_outbox') IS NULL,
            NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'audit_event'::regclass AND contype = 'f')
        """) == "dialycore_audit|t|t|t|t" and local("SELECT to_regclass('public.audit_event') IS NULL") == "t",
          "Clinical and Audit stores are not isolated")
    central("""
        DO $$ BEGIN
            UPDATE audit_event SET outcome = 'UPDATE_ATTEMPT';
            RAISE EXCEPTION 'Central audit rows were editable';
        EXCEPTION WHEN object_not_in_prerequisite_state THEN NULL;
        END $$;
        """)
    payload, status = internal(ISSUER + "/audit")
    check(status == 200, "Audit token issuance was unavailable before revocation")
    query("identity-db", "dialycore_identity", "UPDATE workload_credential SET revoked_at = CURRENT_TIMESTAMP WHERE purpose = 'AUDIT'")
    check(internal(AUDIT, json.loads(payload)["accessToken"], body)[1] == 401
          and internal(ISSUER + "/audit")[1] == 401, "Revocation did not disable Audit authority")
    print("Central Audit passed. Verified protected redacted ingestion, durable delivery, expired leases, concurrency, "
          "downtime and failed-event recovery, revocation, independent storage, and preserved Scheduling attendance.")


if __name__ == "__main__":
    main()
