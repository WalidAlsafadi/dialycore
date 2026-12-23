"""Provision or revoke per-account overrides for the local synthetic demonstration."""

import argparse
import json
from pathlib import Path

import demo_guard
from demo_data import ROLES, connect, locked_manifest
from full_stack import REPORT_GRANTS, config_dir


CLINICAL = {
    "nurse": ("patient.lifecycle.read", "patient.clinical.read", "treatment.access.read",
              "treatment.access.use", "treatment.session-events.read", "treatment.session-events.record"),
    "physician": ("patient.lifecycle.read", "patient.lifecycle.write", "patient.clinical.read",
                  "patient.clinical.write", "treatment.access.read", "treatment.access.approve",
                  "treatment.access.manage", "treatment.session-events.read"),
}
REPORTING = {"nurse": REPORT_GRANTS["demo-nurse"]}


def provision(docker, directory, grants, temporary=False):
    if grants not in (CLINICAL, REPORTING):
        raise RuntimeError("Use one of the supported synthetic local grant plans.")
    by_username = {ROLES[actor][0]: codes for actor, codes in grants.items()}
    return demo_guard.grant(docker, directory, by_username, temporary)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--apply", action="store_true")
    mode.add_argument("--revoke", action="store_true", help="Remove the grants this tooling recorded")
    parser.add_argument("--local-demo", action="store_true")
    parser.add_argument("--reporting", action="store_true", help="Select the persistent nurse Reporting grants")
    parser.add_argument("--config-dir", type=Path)
    args = parser.parse_args()
    grants = REPORTING if args.reporting else CLINICAL
    try:
        if not (args.apply or args.revoke):
            print(json.dumps({"planned_overrides": {ROLES[actor][0]: codes for actor, codes in grants.items()}}))
            return
        if not args.local_demo:
            parser.error("--apply and --revoke require --local-demo")
        directory = config_dir(args.config_dir)
        with locked_manifest(directory), connect(directory) as (docker, api, profiles):
            if args.apply:
                changed = provision(docker, directory, grants)
            else:
                codes = sorted({code for entry in REPORTING.values() for code in entry}) if args.reporting else None
                changed = demo_guard.revoke(docker, directory, codes=codes)
            effective = {actor: set(api.call(actor, "/api/identity/me")["permissions"]) for actor in profiles}
            print(json.dumps({"granted" if args.apply else "revoked": changed, "effective_permissions": {
                ROLES[actor][0]: sorted(codes) for actor, codes in effective.items()}}, sort_keys=True))
            if args.apply and any(not set(codes) <= effective[actor] for actor, codes in grants.items()):
                raise RuntimeError("Some grants remain unavailable. Existing explicit denies are preserved.")
    except (RuntimeError, OSError, ValueError, KeyError) as failure:
        parser.exit(1, f"{failure}\n")


if __name__ == "__main__":
    main()
