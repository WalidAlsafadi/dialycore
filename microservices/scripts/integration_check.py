"""Run seeding, provisioning, verification and idempotency checks against an isolated disposable stack.

Requires DIALYCORE_PROJECT and DIALYCORE_FRONTEND_PORT that differ from the default deployment, and a new
configuration directory. It never touches the default project. It leaves the isolated project stopped.
"""

from concurrent.futures import ThreadPoolExecutor
import argparse
import json
from pathlib import Path
import subprocess
import sys
import time
from uuid import uuid4

import demo_guard
import full_stack
from demo_data import LABEL, ROLES, connect
from final_demo_rbac import REPORTING, provision
from full_stack import ROOT, compose, identity_sql


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def script(directory, name, *args, succeeds=True):
    result = subprocess.run([sys.executable, "-B", str(ROOT / "scripts" / name), "--config-dir", str(directory), *args],
                            text=True, capture_output=True)
    print(f"--- {name} {' '.join(args)} -> exit {result.returncode}", flush=True)
    print(result.stdout[-1500:] + result.stderr[-1500:], flush=True)
    require((result.returncode == 0) == succeeds, f"{name} {' '.join(args)} had an unexpected result.")
    return result.stdout


def last_json(output):
    return json.loads(output.strip().splitlines()[-1])


def sql(docker, directory, service, database, statement):
    return compose(docker, directory, "exec", "-T", service, "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                   "-U", database, "-d", database, capture=True, data=statement)


def idempotency(docker, directory, api):
    """Repeat, conflicting reuse, concurrency, rollback and restart behaviour through the public Gateway."""
    patient = api.call("nurse", "/api/patients?search=DEMO-HOSP-942104")[0]["patientId"]

    def post(actor, path, body, key):
        return api.request(path, api.sessions[actor]["accessToken"], "POST", body, key)

    def prove(name, actor, path, body, changed, identifier):
        key = uuid4()
        with ThreadPoolExecutor(max_workers=6) as pool:
            results = list(pool.map(lambda _: post(actor, path, body, key), range(6)))
        statuses = {status for status, _ in results}
        require(statuses <= {200, 201}, f"{name}: concurrent identical requests returned {sorted(statuses)}.")
        require(len({entry[identifier] for _, entry in results}) == 1, f"{name}: concurrent requests duplicated.")
        replay = post(actor, path, body, key)
        require(replay[0] in (200, 201) and replay[1][identifier] == results[0][1][identifier],
                f"{name}: an identical retry did not return the original record.")
        require(post(actor, path, changed, key)[0] == 409, f"{name}: reused key with different data was accepted.")
        print(f"Idempotency verified for {name}.", flush=True)
        return results[0][1][identifier], key

    room = {"roomName": f"Demo idempotency {uuid4()}", "machineCapacity": 1}
    room_id, room_key = prove("rooms", "nurse", "/api/schedule-rooms", room,
                              {**room, "machineCapacity": 2}, "roomId")
    require(sql(docker, directory, "scheduling-db", "dialycore_scheduling", f"""
        SELECT count(*) FROM outbox_event WHERE event_type = 'ROOM_CREATED' AND payload->>'entity_id' = '{room_id}';
    """) == "1", "A retried write produced duplicate audit events.")
    sheet = {"patientId": patient}
    prove("treatment sheets", "nurse", "/api/treatment-sheets", sheet,
          {**sheet, "plannedStartAt": "2027-02-01T08:00:00Z"}, "sessionId")
    condition = {"conditionName": "Synthetic idempotency condition", "status": "Documented", "notes": LABEL}
    prove("medical conditions", "physician", f"/api/patients/{patient}/medical-conditions", condition,
          {**condition, "status": "Changed"}, "id")
    order = {"patientId": patient, "settings": {"dryWeightKg": 70, "orderedDurationHours": 4, "frequencyPerWeek": 3,
             "bloodFlowMlMin": 200, "dialysateFlowMlMin": 400, "dialyzerType": LABEL}}
    prove("prescriptions", "physician", "/api/prescriptions", order,
          {**order, "settings": {**order["settings"], "dryWeightKg": 71}}, "versionId")
    investigation = {"patientId": patient, "laboratoryName": LABEL, "collectedAt": "2026-12-09T07:00:00Z",
                     "testName": "Synthetic idempotency observation", "testCode": "DEMO", "specimen": "Synthetic"}
    prove("laboratory investigations", "nurse", "/api/lab-investigations", investigation,
          {**investigation, "specimen": "Changed"}, "investigationId")

    # The room has one machine. A rejected booking must not leave a claim that blocks its later retry.
    booking = {"patientId": patient, "roomId": room_id, "appointmentDate": "2027-02-02", "period": "DEMO-AM"}
    first = api.call("nurse", "/api/schedule-occurrences", "POST", booking, uuid4(), 201)
    other = api.call("nurse", "/api/patients?search=DEMO-HOSP-942105")[0]["patientId"]
    key = uuid4()
    rejected = {**booking, "patientId": other}
    require(post("nurse", "/api/schedule-occurrences", rejected, key)[0] == 409, "The full room accepted a booking.")
    api.call("nurse", f"/api/schedule-occurrences/{first['occurrenceId']}/status", "PATCH",
             {"status": "CANCELLED", "reason": LABEL}, uuid4())
    require(post("nurse", "/api/schedule-occurrences", rejected, key)[0] == 201,
            "A rolled back request left its idempotency key unusable.")
    print("Capacity rejection rolled back cleanly and the same key succeeded afterwards.", flush=True)

    compose(docker, directory, "restart", "scheduling-service", capture=True)
    compose(docker, directory, "up", "-d", "--no-deps", "--no-recreate", "--wait", "--wait-timeout", "180",
            "scheduling-service", capture=True)
    for attempt in range(90):
        status, result = post("nurse", "/api/schedule-rooms", room, room_key)
        if status == 201:
            break
        require(status in (500, 502, 503, 504), f"Retry after restart returned {status}.")
        time.sleep(1)
        api.login("nurse")
    require(status == 201 and result["roomId"] == room_id, "A retry after restart did not replay the original room.")
    print("Idempotency claim survived a service restart.", flush=True)


def administration(api):
    """Staff and permission management, audit search and sign-in throttling through the public Gateway."""
    def get(actor, path):
        return api.request(path, api.sessions[actor]["accessToken"])

    def put(actor, path, body):
        return api.request(path, api.sessions[actor]["accessToken"], "PUT", body)

    for actor in ("nurse", "physician", "admin"):
        require(get(actor, "/api/audit/events")[0] == 403, f"{actor} read audit history without audit.read.")
    require(get("nurse", "/api/identity/staff")[0] == 403, "A nurse listed staff accounts.")
    status, staff = get("admin", "/api/identity/staff")
    require(status == 200, "The administrator could not list staff.")
    ids = {member["username"]: member["staffId"] for member in staff}
    grant = {"effect": "ALLOW", "reason": "Synthetic audit review"}
    require(put("admin", f"/api/identity/staff/{ids['demo-admin']}/permissions/audit.read", grant)[0] == 403,
            "The administrator granted a permission to their own account.")
    require(put("nurse", f"/api/identity/staff/{ids['demo-physician']}/permissions/audit.read", grant)[0] == 403,
            "A nurse changed a permission.")

    target = f"/api/identity/staff/{ids['demo-physician']}/permissions/audit.read"
    require(put("admin", target, grant)[0] == 200, "The audit permission could not be granted.")
    status, page = get("physician", "/api/audit/events?limit=100")
    require(status == 200 and page["events"], "The granted account could not read audit history.")
    status, reads = get("physician", "/api/audit/events?action=AUDIT_EVENTS_READ")
    require(status == 200 and any(event["actorName"] for event in reads["events"]), "Audit reads were not recorded.")
    status, signed = get("physician", "/api/audit/events?action=SHEET_SIGNED&limit=1")
    require(status == 200 and len(signed["events"]) == 1, "A signed treatment is missing from central audit.")
    patient = signed["events"][0]["patientId"]
    status, scoped = get("physician", f"/api/audit/events?patientId={patient}&limit=100")
    require(status == 200 and {event["patientId"] for event in scoped["events"]} == {patient},
            "The patient filter returned other records.")
    require(get("physician", "/api/audit/events?limit=101")[0] == 400, "An oversized page was accepted.")
    require(put("admin", target, {**grant, "effect": "DEFAULT"})[0] == 200, "The permission could not be reset.")
    require(get("physician", "/api/audit/events")[0] == 403, "A removed permission still allowed access.")

    status_path = f"/api/identity/staff/{ids['demo-nurse']}/active"
    require(put("admin", status_path, {"active": False, "reason": "Synthetic leave"})[0] == 200,
            "The account could not be deactivated.")
    require(get("nurse", "/api/identity/me")[0] == 401, "A deactivated account kept its session.")
    require(put("admin", status_path, {"active": True, "reason": "Synthetic return"})[0] == 200,
            "The account could not be reactivated.")
    api.login("nurse")
    status, changes = get("admin", "/api/identity/staff-changes")
    require(status == 200 and {"STAFF_PERMISSION_SET", "STAFF_DEACTIVATED", "STAFF_ACTIVATED"}
            <= {change["action"] for change in changes if change["reason"]}, "Staff changes were not audited.")
    print("Staff administration and audit search verified.", flush=True)

    attempt = {"username": "demo-unknown", "password": "synthetic-wrong-value", "deviceLabel": "Throttle check"}
    answers = [api.request("/api/identity/login", method="POST", body=attempt)[0] for _ in range(6)]
    require(answers == [401] * 5 + [429], f"Failed sign-ins were not throttled: {answers}.")
    print("Sign-in throttling verified.", flush=True)


def overrides(docker, directory):
    return identity_sql(docker, directory, """
        SELECT COALESCE(string_agg(a.username || ':' || o.permission_code || ':' || o.allowed, ','
            ORDER BY a.username, o.permission_code), '')
        FROM staff_permission_overrides o JOIN staff_accounts a USING (staff_id);
    """)


def wait_for_routes(docker, directory):
    """Gateway and service-to-service discovery caches can trail the container health checks."""
    patient = "patientId=00000000-0000-0000-0000-000000000000"
    routes = ("/api/patients", "/api/schedule-rooms", "/api/medications", f"/api/prescriptions?{patient}",
              f"/api/treatment-sheets?{patient}", f"/api/lab-investigations?{patient}")
    with connect(directory) as (_, api, _):
        for attempt in range(90):
            token = api.sessions["nurse"]["accessToken"]
            if all(api.request(route, token)[0] == 200 for route in routes):
                break
            time.sleep(2)
        else:
            raise RuntimeError("The Gateway routes did not become ready.")
    time.sleep(20)


def run(directory, start_arguments):
    script_args = [sys.executable, "-B", str(ROOT / "scripts/full_stack.py"), "--config-dir", str(directory)]
    subprocess.run([*script_args, "start", "--initialize", "--demo-permissions", "--disposable", *start_arguments],
                   check=True)
    docker = full_stack.tool("docker")
    require(demo_guard.require_synthetic(docker, directory)["disposable"], "The test stack is not disposable.")
    wait_for_routes(docker, directory)

    require(last_json(script(directory, "demo_data.py", "--apply", "--local-demo"))["new_writes"],
            "The first seed wrote nothing.")
    require(last_json(script(directory, "demo_data.py", "--apply", "--local-demo"))["new_writes"] == {},
            "The seed replay wrote records.")
    baseline = overrides(docker, directory)
    require(last_json(script(directory, "final_demo_rbac.py", "--apply", "--local-demo"))["granted"],
            "No clinical grants were added.")
    require(last_json(script(directory, "final_demo_rbac.py", "--apply", "--local-demo"))["granted"] == [],
            "The grant replay added rows.")

    deny = """INSERT INTO staff_permission_overrides
        SELECT staff_id, 'reporting.export', FALSE FROM staff_accounts WHERE username = 'demo-nurse';"""
    identity_sql(docker, directory, deny)
    script(directory, "final_demo_rbac.py", "--apply", "--local-demo", "--reporting", succeeds=False)
    require("demo-nurse:reporting.export:false" in overrides(docker, directory), "An explicit deny was overwritten.")
    script(directory, "final_demo_rbac.py", "--revoke", "--local-demo", "--reporting")
    require("demo-nurse:reporting.export:false" in overrides(docker, directory), "Revocation removed an explicit deny.")
    identity_sql(docker, directory, "DELETE FROM staff_permission_overrides WHERE NOT allowed;")

    check = ("final_demo_check.py", "--local-demo", "--reporting", "--outages")
    script(directory, *check)
    granted = overrides(docker, directory)
    require(last_json(script(directory, *check))["new_seed_writes"] == {}, "The check replay wrote fixtures.")
    require(overrides(docker, directory) == granted, "The verification changed the permission overrides.")

    # Simulate a verification that was killed between granting and cleanup.
    provision(docker, directory, REPORTING, temporary=True)
    require("reporting." in overrides(docker, directory), "The temporary grant was not created.")
    script(directory, "final_demo_rbac.py", "--apply", "--local-demo")
    require("reporting." not in overrides(docker, directory), "Interrupted temporary grants were not recovered.")
    named = identity_sql(docker, directory, """
        SELECT count(*) FILTER (WHERE detail IS NULL) FROM identity_audit_outbox
        WHERE action LIKE 'LOCAL_DEMO_PERMISSION%';
    """)
    require(named == "0", "A provisioning audit row does not name its permission.")

    with connect(directory) as (_, api, _):
        idempotency(docker, directory, api)

    with connect(directory) as (_, api, _):
        administration(api)

    script(directory, "final_demo_rbac.py", "--revoke", "--local-demo")
    # Start-up grants are receipted too, so a full revocation returns to the role definitions alone.
    require(overrides(docker, directory) == "", "Revocation left demonstration overrides behind.")
    require(baseline, "The start-up demonstration grants were missing.")
    require(identity_sql(docker, directory, """
        SELECT count(*) FROM device_sessions WHERE device_label = 'Academic dataset seeder' AND revoked_at IS NULL;
    """) == "0", "Tooling sessions remain active.")
    print("Isolated integration check passed.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="A configuration directory that does not exist yet")
    parser.add_argument("--no-build", action="store_true", help="Reuse images already built for this project")
    args = parser.parse_args()
    if full_stack.PROJECT == full_stack.DEFAULT_PROJECT or full_stack.FRONTEND_PORT == 3000:
        parser.error("Set DIALYCORE_PROJECT and DIALYCORE_FRONTEND_PORT to isolated values.")
    directory = args.directory.resolve()
    try:
        run(directory, ["--no-build"] if args.no_build else [])
    except (RuntimeError, OSError, ValueError, KeyError, subprocess.CalledProcessError) as failure:
        parser.exit(1, f"{failure}\n")
    finally:
        if (directory / "stack.env").is_file():
            subprocess.run([sys.executable, "-B", str(ROOT / "scripts/full_stack.py"), "--config-dir",
                            str(directory), "stop"], check=False)


if __name__ == "__main__":
    main()
