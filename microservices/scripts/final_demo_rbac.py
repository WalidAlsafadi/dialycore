"""Provision per-account overrides for the initialized local synthetic demonstration."""

import argparse
import json
from pathlib import Path
from uuid import UUID

from demo_data import LocalApi, ROLES, locked_manifest
from full_stack import REPORT_GRANTS, compose, config_dir, identity_sql, local_docker, tool


CLINICAL = {
    "nurse": ("patient.lifecycle.read", "patient.clinical.read", "treatment.access.read",
              "treatment.access.use", "treatment.session-events.read", "treatment.session-events.record"),
    "physician": ("patient.lifecycle.read", "patient.lifecycle.write", "patient.clinical.read",
                  "patient.clinical.write", "treatment.access.read", "treatment.access.approve",
                  "treatment.access.manage", "treatment.session-events.read"),
}
REPORTING = {"nurse": REPORT_GRANTS["demo-nurse"]}
ACCOUNTS = {"nurse": "Demo Nurse", "physician": "Demo Physician", "admin": "Demo Administrator"}


def connect(directory):
    docker = tool("docker")
    local_docker(docker)
    if compose(docker, directory, "--profile", "browser", "port", "frontend", "8080",
               capture=True) != "127.0.0.1:3000":
        raise RuntimeError("The unified dialycore project must own the expected loopback frontend.")
    config = dict(line.split("=", 1) for line in (directory / "stack.env").read_text(encoding="utf-8").splitlines()
                  if "=" in line)
    api = LocalApi({actor: config[f"DEMO_{actor.upper()}_PASSWORD"] for actor in ROLES})
    profiles = {}
    for actor, (_, role) in ROLES.items():
        api.login(actor)
        profile = api.call(actor, "/api/identity/me")
        if profile["roles"] != [role] or profile["displayName"] != ACCOUNTS[actor]:
            raise RuntimeError(f"Unexpected synthetic identity for {actor}.")
        profiles[actor] = profile
    if set(profiles["admin"]["permissions"]) != {"identity.staff.manage"}:
        raise RuntimeError("Unexpected eligibility for the synthetic administrator.")
    return docker, api, profiles


def provision(docker, directory, profiles, grants):
    if grants not in (CLINICAL, REPORTING):
        raise RuntimeError("Use one of the supported synthetic local grant plans.")
    requested = [(str(UUID(profiles[actor]["staffId"])), ROLES[actor][0], ACCOUNTS[actor], ROLES[actor][1], code)
                 for actor, permissions in grants.items() for code in permissions]
    values = ", ".join("(" + ", ".join(f"'{value}'" for value in entry) + ")" for entry in requested)
    # Static permission codes and account metadata are defined here. UUIDs are parsed before SQL interpolation.
    result = identity_sql(docker, directory, f"""
        WITH planned(staff_id, username, display_name, role_code, permission_code) AS (VALUES {values}),
        inserted AS (
            INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
            SELECT acct.staff_id, p.permission_code, TRUE
            FROM planned p
            JOIN staff_accounts acct ON acct.staff_id = p.staff_id::uuid AND acct.username = p.username
                AND acct.active AND acct.display_name = p.display_name
            JOIN staff_account_roles roles ON roles.staff_id = acct.staff_id AND roles.role_code = p.role_code
            JOIN permissions perm ON perm.permission_code = p.permission_code
            ON CONFLICT DO NOTHING
            RETURNING staff_id, permission_code
        ), audit AS (
            INSERT INTO identity_audit_outbox
                (event_id, actor_label, action, outcome, entity_id, request_id, occurred_at)
            SELECT gen_random_uuid(), 'Local synthetic demo provisioning', 'LOCAL_DEMO_PERMISSION_GRANTED',
                'SUCCESS', staff_id, gen_random_uuid(), clock_timestamp() FROM inserted
        )
        SELECT COALESCE(json_agg(json_build_array(staff_id, permission_code) ORDER BY staff_id, permission_code), '[]')
        FROM inserted;
    """)
    return json.loads(result)


def remove_temporary_reporting(docker, directory, profiles, inserted):
    nurse = str(UUID(profiles["nurse"]["staffId"]))
    if not inserted:
        return
    if any(staff != nurse or code not in REPORTING["nurse"] for staff, code in inserted):
        raise RuntimeError("The cleanup receipt contains an unexpected grant.")
    codes = ", ".join(f"'{code}'" for _, code in inserted)
    identity_sql(docker, directory, f"""
        WITH removed AS (
            DELETE FROM staff_permission_overrides
            WHERE staff_id = '{nurse}' AND allowed AND permission_code IN ({codes})
            RETURNING staff_id
        )
        INSERT INTO identity_audit_outbox
            (event_id, actor_label, action, outcome, entity_id, request_id, occurred_at)
        SELECT gen_random_uuid(), 'Local synthetic demo verification', 'LOCAL_DEMO_PERMISSION_REMOVED',
            'SUCCESS', staff_id, gen_random_uuid(), clock_timestamp() FROM removed;
    """)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--apply", action="store_true")
    parser.add_argument("--local-demo", action="store_true")
    parser.add_argument("--reporting", action="store_true", help="Opt in to persistent nurse Reporting grants")
    parser.add_argument("--config-dir", type=Path)
    args = parser.parse_args()
    grants = REPORTING if args.reporting else CLINICAL
    try:
        print(json.dumps({"planned_overrides": {ROLES[actor][0]: permissions for actor, permissions in grants.items()}}))
        if not args.apply:
            return
        if not args.local_demo:
            parser.error("--apply requires --local-demo")
        directory = config_dir(args.config_dir)
        docker, api, profiles = connect(directory)
        with locked_manifest(directory):
            inserted = provision(docker, directory, profiles, grants)
        usernames = {profile["staffId"]: ROLES[actor][0] for actor, profile in profiles.items()}
        effective = {ROLES[actor][0]: sorted(api.call(actor, "/api/identity/me")["permissions"]) for actor in profiles}
        print(json.dumps({"inserted": [[usernames[staff], code] for staff, code in inserted],
                          "effective_permissions": effective}, sort_keys=True))
        if any(not set(permissions).issubset(effective[ROLES[actor][0]]) for actor, permissions in grants.items()):
            raise RuntimeError("Some grants remain unavailable. Existing explicit denies are preserved.")
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
