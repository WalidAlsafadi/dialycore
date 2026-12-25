"""Positive identification of a synthetic deployment, and receipted demonstration grants.

Writes by the demonstration tooling are allowed only when a deployment marker stored in the Identity
database matches the one in the private configuration directory, every staff account is one of the
synthetic demonstration accounts, and every patient uses the reserved DC-/ZZ- identifiers.
"""

import argparse
import json
from pathlib import Path
from uuid import UUID, uuid4

import full_stack
from full_stack import compose, config_dir, identity_sql, local_docker, tool


MARKER_FILE = "synthetic-deployment.json"
# Named synthetic staff that the data loader created, as {username: staffId}. Kept in the private configuration.
SYNTHETIC_ACCOUNTS_FILE = "synthetic-accounts.json"
ACCOUNTS = {"demo-nurse": ("Demo Nurse", "NURSE"), "demo-physician": ("Demo Physician", "PHYSICIAN"),
            "demo-admin": ("Demo Administrator", "SYSTEM_ADMIN")}


def account_rows(docker, directory):
    return json.loads(identity_sql(docker, directory, """
        SELECT COALESCE(json_agg(json_build_object('staffId', a.staff_id, 'username', a.username,
            'displayName', a.display_name, 'active', a.active,
            'roles', (SELECT COALESCE(json_agg(r.role_code ORDER BY r.role_code), '[]')
                      FROM staff_account_roles r WHERE r.staff_id = a.staff_id))), '[]')
        FROM staff_accounts a;
    """))


def require_synthetic_accounts(docker, directory):
    """The three demonstration accounts must be intact. Any other account must be one the data loader recorded."""
    rows = {row["username"]: row for row in account_rows(docker, directory)}
    ledger = directory / SYNTHETIC_ACCOUNTS_FILE
    recorded = json.loads(ledger.read_text(encoding="utf-8")) if ledger.is_file() else {}
    unknown = [name for name, row in rows.items() if name not in ACCOUNTS and (
        name not in recorded or recorded[name] not in (None, row["staffId"]))]
    if not set(ACCOUNTS) <= set(rows) or unknown:
        raise RuntimeError("Refusing to write: the staff accounts are not exactly the synthetic demonstration set.")
    for username, (display_name, role) in ACCOUNTS.items():
        row = rows[username]
        if row["displayName"] != display_name or row["roles"] != [role] or not row["active"]:
            raise RuntimeError(f"Refusing to write: unexpected account metadata for {username}.")
    return rows


def patient_counts(docker, directory):
    counts = compose(docker, directory, "exec", "-T", "patient-db", "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                     "-U", "dialycore_patient", "-d", "dialycore_patient", capture=True, data="""
        SELECT count(*) || ' ' || count(*) FILTER (WHERE hospital_patient_number !~ '^DC-[0-9]{6}$'
                                                     OR government_id !~ '^ZZ-[0-9]{8}$')
        FROM patients;
    """)
    total, outside = counts.split()
    return int(total), int(outside)


def require_synthetic_patients(docker, directory):
    total, outside = patient_counts(docker, directory)
    if outside:
        raise RuntimeError(f"Refusing to write: {outside} of {total} patient records are outside the reserved "
                           "synthetic DC-/ZZ- identifier namespace.")
    return total


def require_synthetic(docker, directory):
    """Return the verified marker, or raise before any write."""
    marker_file = directory / MARKER_FILE
    if not marker_file.is_file():
        raise RuntimeError("Refusing to write: this deployment is not marked as synthetic. Review it, then run "
                           "demo_guard.py mark --local-demo.")
    marker = json.loads(marker_file.read_text(encoding="utf-8"))
    stored = identity_sql(docker, directory, """
        SELECT json_build_object('deploymentId', deployment_id, 'project', compose_project, 'disposable', disposable)
        FROM synthetic_deployment_marker;
    """)
    if not stored or json.loads(stored) != marker or marker["project"] != full_stack.PROJECT:
        raise RuntimeError("Refusing to write: the deployment marker does not match this configuration and project.")
    require_synthetic_accounts(docker, directory)
    require_synthetic_patients(docker, directory)
    return marker


def mark(docker, directory, disposable=False):
    """Declare a deployment synthetic after checking that nothing in it contradicts the declaration."""
    if (directory / MARKER_FILE).exists():
        return require_synthetic(docker, directory)
    if disposable and full_stack.PROJECT == full_stack.DEFAULT_PROJECT:
        raise RuntimeError("Only an isolated project can be disposable. Set DIALYCORE_PROJECT.")
    require_synthetic_accounts(docker, directory)
    total = require_synthetic_patients(docker, directory)
    if disposable and total:
        raise RuntimeError("Only an empty deployment can be marked disposable.")
    marker = {"deploymentId": str(uuid4()), "project": full_stack.PROJECT, "disposable": disposable}
    # The project name is validated on import, and the other values are generated here.
    identity_sql(docker, directory, f"""
        INSERT INTO synthetic_deployment_marker (deployment_id, compose_project, disposable)
        VALUES ('{marker["deploymentId"]}', '{marker["project"]}', {"TRUE" if disposable else "FALSE"});
    """)
    (directory / MARKER_FILE).write_text(json.dumps(marker), encoding="utf-8")
    return marker


def grant(docker, directory, grants, temporary=False):
    """Add missing ALLOW overrides. Existing overrides, including explicit denies, are never changed.

    The override, its receipt and its audit row are written by one statement. Returns [username, code] pairs.
    """
    require_synthetic(docker, directory)
    run_id = str(uuid4())
    # Usernames and permission codes come from constants in this repository.
    values = ", ".join(f"('{username}', '{ACCOUNTS[username][0]}', '{ACCOUNTS[username][1]}', '{code}')"
                       for username, codes in grants.items() for code in codes)
    return json.loads(identity_sql(docker, directory, f"""
        WITH planned(username, display_name, role_code, permission_code) AS (VALUES {values}),
        inserted AS (
            INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
            SELECT a.staff_id, p.permission_code, TRUE
            FROM planned p
            JOIN staff_accounts a ON a.username = p.username AND a.display_name = p.display_name AND a.active
            JOIN staff_account_roles r ON r.staff_id = a.staff_id AND r.role_code = p.role_code
            JOIN permissions known ON known.permission_code = p.permission_code
            ON CONFLICT DO NOTHING
            RETURNING staff_id, permission_code
        ), receipt AS (
            INSERT INTO demo_grant_receipt (run_id, staff_id, permission_code, temporary)
            SELECT '{run_id}', staff_id, permission_code, {"TRUE" if temporary else "FALSE"} FROM inserted
        ), audit AS (
            INSERT INTO identity_audit_outbox
                (event_id, actor_label, action, outcome, entity_id, request_id, occurred_at, detail)
            SELECT gen_random_uuid(), 'Local synthetic demo provisioning', 'LOCAL_DEMO_PERMISSION_GRANTED',
                'SUCCESS', staff_id, '{run_id}', clock_timestamp(), permission_code FROM inserted
        )
        SELECT COALESCE(json_agg(json_build_array(a.username, i.permission_code)
            ORDER BY a.username, i.permission_code), '[]')
        FROM inserted i JOIN staff_accounts a ON a.staff_id = i.staff_id;
    """))


def revoke(docker, directory, temporary_only=False, codes=None):
    """Remove overrides that hold an open receipt, then confirm that they are gone. Returns [username, code] pairs."""
    require_synthetic(docker, directory)
    selected = "g.revoked_at IS NULL"
    if temporary_only:
        selected += " AND g.temporary"
    if codes:
        if any(not code.replace(".", "").replace("-", "").isalpha() for code in codes):
            raise RuntimeError("Unexpected permission code.")
        selected += " AND g.permission_code IN (" + ", ".join(f"'{code}'" for code in codes) + ")"
    result = json.loads(identity_sql(docker, directory, f"""
        WITH closed AS (
            UPDATE demo_grant_receipt g SET revoked_at = clock_timestamp() WHERE {selected}
            RETURNING g.run_id, g.staff_id, g.permission_code
        ), removed AS (
            DELETE FROM staff_permission_overrides o USING closed c
            WHERE o.staff_id = c.staff_id AND o.permission_code = c.permission_code AND o.allowed
            RETURNING o.staff_id, o.permission_code, c.run_id
        ), audit AS (
            INSERT INTO identity_audit_outbox
                (event_id, actor_label, action, outcome, entity_id, request_id, occurred_at, detail)
            SELECT gen_random_uuid(), 'Local synthetic demo provisioning', 'LOCAL_DEMO_PERMISSION_REMOVED',
                'SUCCESS', staff_id, run_id, clock_timestamp(), permission_code FROM removed
        )
        SELECT json_build_object(
            'closed', (SELECT COALESCE(json_agg(json_build_array(staff_id, permission_code)), '[]') FROM closed),
            'removed', (SELECT COALESCE(json_agg(json_build_array(a.username, r.permission_code)
                ORDER BY a.username, r.permission_code), '[]')
                FROM removed r JOIN staff_accounts a ON a.staff_id = r.staff_id));
    """))
    if result["closed"]:
        # A separate statement, so it observes the committed result of the one above.
        pairs = ", ".join(f"('{UUID(staff)}'::uuid, '{code}')" for staff, code in result["closed"])
        remaining = identity_sql(docker, directory, f"""
            SELECT count(*) FROM staff_permission_overrides
            WHERE allowed AND (staff_id, permission_code) IN (VALUES {pairs});
        """)
        if remaining != "0":
            raise RuntimeError("Demonstration grants could not be verified as removed.")
    return result["removed"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("mark", "check"))
    parser.add_argument("--local-demo", action="store_true", required=True,
                        help="Confirm that this local deployment holds synthetic data only")
    parser.add_argument("--disposable", action="store_true", help="Allow outage tests. Isolated, empty projects only")
    parser.add_argument("--config-dir", type=Path)
    args = parser.parse_args()
    try:
        directory = config_dir(args.config_dir)
        docker = tool("docker")
        local_docker(docker)
        marker = (mark(docker, directory, args.disposable) if args.action == "mark"
                  else require_synthetic(docker, directory))
        print(f"Synthetic deployment verified: project {marker['project']}, "
              f"deployment {UUID(marker['deploymentId'])}, disposable={marker['disposable']}.")
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
