"""Operate the persistent, synthetic DialyCore Compose project."""

import argparse
import base64
import csv
import hashlib
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_PROJECT = "dialycore"
# A second, isolated deployment can run beside the default one for tests.
PROJECT = os.environ.get("DIALYCORE_PROJECT", DEFAULT_PROJECT)
if not re.fullmatch(r"[a-z0-9][a-z0-9_-]{0,62}", PROJECT):
    raise SystemExit("DIALYCORE_PROJECT must be a lowercase Compose project name.")
FRONTEND_PORT = int(os.environ.get("DIALYCORE_FRONTEND_PORT", "3000"))
FRONTEND_IMAGE = f"{PROJECT}-frontend:latest"
OVERLAYS = ("", ".staff", ".orders", ".scheduling", ".workload", ".audit",
            ".laboratory", ".reporting", ".frontend")
PASSWORDS = tuple(f"{name}_DB_PASSWORD" for name in
                  ("PATIENT", "TREATMENT", "IDENTITY", "ORDERS", "SCHEDULING", "LAB", "AUDIT")) + (
    "DEMO_NURSE_PASSWORD", "DEMO_PHYSICIAN_PASSWORD", "DEMO_ADMIN_PASSWORD",
)
PKI = ("identity-service", "scheduling-service", "treatment-service", "treatment-attendance",
       "scheduling-attendance", "audit-service", "treatment-audit", "reporting-audit")
DEMO_GRANTS = {
    "demo-nurse": (
        "scheduling.read", "scheduling.book", "scheduling.outcomes", "scheduling.resources",
        "orders.catalog.submit", "laboratory.read", "laboratory.create",
        "laboratory.serology.read", "laboratory.serology.create",
        "laboratory.culture.read", "laboratory.culture.create",
    ),
    "demo-physician": (
        "orders.catalog.approve", "laboratory.read", "laboratory.correct",
        "laboratory.serology.read", "laboratory.serology.correct",
        "laboratory.culture.read", "laboratory.culture.correct",
    ),
}
REPORT_GRANTS = {"demo-nurse": ("reporting.patient.read", "reporting.unit.read", "reporting.export")}


def tool(name, *locations):
    command = shutil.which(name) or next((str(path) for path in locations if path.is_file()), None)
    if command is None:
        raise RuntimeError(f"{name} was not found. See the deployment prerequisites.")
    return command


def run(*args, capture=False, data=None, env=None, operation, cwd=None):
    result = subprocess.run(args, input=data, text=True, stdout=subprocess.PIPE if capture else None,
                            stderr=subprocess.PIPE, env=env, cwd=cwd)
    if result.returncode:
        detail = result.stderr.lower()
        if any(value in detail for value in ("address already in use", "port is already allocated", "ports are not available")):
            raise RuntimeError("A host port is already occupied. Inspect Docker and the host; no unrelated container was stopped.")
        raise RuntimeError(f"{operation} failed (exit {result.returncode}). Check tool availability and container health.")
    return result.stdout.strip() if capture else None


def config_dir(value):
    if value is None:
        if os.name == "nt":
            value = Path(os.environ["LOCALAPPDATA"]) / "DialyCore"
        else:
            value = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "DialyCore"
    directory = value.resolve()
    if PROJECT != DEFAULT_PROJECT and directory.name == "DialyCore":
        raise RuntimeError("An isolated project needs its own --config-dir.")
    if directory.is_relative_to(ROOT.parent):
        raise RuntimeError("The local configuration must be outside the repository.")
    if any(char in directory.as_posix() for char in "'\r\n"):
        raise RuntimeError("The local configuration path cannot contain apostrophes or line breaks.")
    return directory


def create_private_dir(directory):
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    if os.name == "nt":
        identity = run("whoami", "/user", "/fo", "csv", "/nh", capture=True, operation="Read Windows user SID")
        sid = next(csv.reader([identity]))[1]
        run("icacls", str(directory), "/inheritance:r", "/grant:r", f"*{sid}:(OI)(CI)F",
            capture=True, operation="Restrict configuration directory to the current Windows user")


def config_paths(directory):
    return {
        "STAFF_PRIVATE_KEY_FILE": directory / "private.pem",
        "STAFF_PUBLIC_KEY_FILE": directory / "public.pem",
        "WORKLOAD_PKI_DIR": directory / "workload",
    }


def validate_certificates(directory):
    git_bin = Path(os.environ.get("ProgramFiles", "/")) / "Git/usr/bin"
    openssl = tool("openssl", git_bin / "openssl.exe")
    pki = directory / "workload"
    for name in (*PKI, "workload-ca"):
        run(openssl, "x509", "-in", str(pki / f"{name}.crt"), "-noout", "-checkend", "0",
            capture=True, operation=f"Validate {name} certificate expiration")


def compose_env(directory):
    env_file = directory / "stack.env"
    if not env_file.is_file():
        raise RuntimeError("Persistent stack.env is missing. Initialize fresh storage explicitly or recover the original configuration.")
    paths = config_paths(directory)
    pki = paths["WORKLOAD_PKI_DIR"]
    required = [paths["STAFF_PRIVATE_KEY_FILE"], paths["STAFF_PUBLIC_KEY_FILE"],
                pki / "workload-ca.crt", pki / "workload-trust.p12"]
    required += [pki / f"{name}.{suffix}" for name in PKI for suffix in ("crt", "key")]
    for path in required:
        if not path.is_file() or path.stat().st_size == 0:
            raise RuntimeError(f"Incomplete configuration: {path.name} is missing or empty. Recover the original material.")
    entries = dict(line.split("=", 1) for line in env_file.read_text(encoding="utf-8").splitlines()
                   if line and not line.startswith("#") and "=" in line)
    for name in PASSWORDS:
        if not re.fullmatch(r"[0-9a-f]{48}", entries.get(name, "")):
            raise RuntimeError(f"{name} must contain a configured 48-character hex password.")
    if any(entries.get(key) != f"'{path.as_posix()}'" for key, path in paths.items()):
        raise RuntimeError("Configuration paths must match this directory. Restore the original paths or update the three path entries.")
    environment = {key: value for key, value in os.environ.items()
                   if key.upper() not in entries and not key.upper().startswith("COMPOSE_")}
    environment.update(DIALYCORE_FRONTEND_PORT=str(FRONTEND_PORT), DIALYCORE_FRONTEND_IMAGE=FRONTEND_IMAGE)
    return environment


def local_docker(docker):
    endpoint = run(docker, "context", "inspect", "--format", "{{.Endpoints.docker.Host}}",
                   capture=True, operation="Inspect Docker context")
    if os.environ.get("DOCKER_HOST") or not endpoint.startswith(("unix://", "npipe://")):
        raise RuntimeError("Select a local Docker socket context and unset DOCKER_HOST for this synthetic deployment.")


def initialize(docker, directory):
    if directory.exists():
        raise RuntimeError("The configuration directory already exists. Reuse it or recover its original material.")
    for resource, command in (("volumes", ("volume", "ls")), ("containers", ("ps", "-a"))):
        existing = run(docker, *command, "--filter", f"label=com.docker.compose.project={PROJECT}", "--quiet",
                       capture=True, operation=f"Inspect existing project {resource}")
        if existing:
            raise RuntimeError(f"Existing {PROJECT} {resource} require their original configuration. Initialization refused.")
    git_root = Path(os.environ.get("ProgramFiles", "/")) / "Git"
    java_bin = Path(os.environ.get("JAVA_HOME", "/")) / "bin"
    openssl = tool("openssl", git_root / "usr/bin/openssl.exe")
    bash = tool("bash", git_root / "bin/bash.exe")
    if os.name == "nt" and (git_root / "bin/bash.exe").is_file():
        bash = str(git_root / "bin/bash.exe")
    keytool = tool("keytool", java_bin / "keytool.exe", java_bin / "keytool")
    create_private_dir(directory)
    paths = config_paths(directory)
    private, public, pki = paths.values()
    pki.mkdir(mode=0o700)
    run(openssl, "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", str(private),
        capture=True, operation="Generate Identity signing key")
    run(openssl, "pkey", "-in", str(private), "-pubout", "-out", str(public),
        capture=True, operation="Generate Identity verification key")
    env = os.environ.copy()
    env["PATH"] = os.pathsep.join((str(Path(openssl).parent), str(Path(keytool).parent), env["PATH"]))
    run(bash, (ROOT / "scripts/prepare_workload_ci.sh").as_posix(), ".", "local", cwd=pki, env=env,
        capture=True, operation="Generate local workload PKI")
    if os.name != "nt":
        # Containers use UID 10001; host traversal remains restricted by the parent directory.
        private.chmod(0o444)
        public.chmod(0o444)
    lines = [f"{name}={secrets.token_hex(24)}" for name in PASSWORDS]
    lines += [f"{name}='{path.as_posix()}'" for name, path in paths.items()]
    descriptor = os.open(directory / "stack.env", os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as env_file:
        env_file.write("\n".join(lines) + "\n")


def compose(docker, directory, *args, capture=False, data=None):
    files = [value for suffix in OVERLAYS for value in ("-f", str(ROOT / f"compose{suffix}.yml"))]
    return run(docker, "compose", "--parallel", "1", "-p", PROJECT, "--env-file", str(directory / "stack.env"),
               *files, *args, env=compose_env(directory), capture=capture, data=data, operation=f"Compose {args[0]}")


def identity_sql(docker, directory, statement):
    return compose(docker, directory, "exec", "-T", "identity-db", "psql", "-X", "-qAt",
                   "-v", "ON_ERROR_STOP=1", "-U", "dialycore_identity", "-d", "dialycore_identity",
                   capture=True, data=statement)


def thumbprint(directory, name):
    cert = directory / "workload" / f"{name}.crt"
    der = ssl.PEM_cert_to_DER_cert(cert.read_text(encoding="ascii"))
    return base64.urlsafe_b64encode(hashlib.sha256(der).digest()).decode("ascii").rstrip("=")


def verify_workloads(docker, directory, enroll):
    lookup = thumbprint(directory, "treatment-service")
    audit = thumbprint(directory, "treatment-audit")
    enrollment = ""
    if enroll:
        enrollment = f"""
            INSERT INTO workload_credential (certificate_thumbprint, workload_id, purpose)
            VALUES ('{lookup}', 'treatment-service', 'SCHEDULING'), ('{audit}', 'treatment-service', 'AUDIT')
            ON CONFLICT DO NOTHING;
            INSERT INTO workload_credential_scope (certificate_thumbprint, scope)
            VALUES ('{lookup}', 'scheduling.attendance.confirm') ON CONFLICT DO NOTHING;
        """
    result = identity_sql(docker, directory, f"""
        BEGIN;
        {enrollment}
        DO $verify$
        BEGIN
            IF (SELECT count(*) FROM workload_credential
                WHERE workload_id = 'treatment-service' AND revoked_at IS NULL
                  AND ((certificate_thumbprint = '{lookup}' AND purpose = 'SCHEDULING')
                    OR (certificate_thumbprint = '{audit}' AND purpose = 'AUDIT'))) <> 2
                OR NOT EXISTS (SELECT FROM workload_credential_scope
                    WHERE certificate_thumbprint = '{lookup}' AND scope = 'scheduling.attendance.confirm')
            THEN RAISE EXCEPTION 'Missing or revoked workload credential'; END IF;
        END $verify$;
        COMMIT;
        SELECT 'ready';
    """)
    if result != "ready":
        raise RuntimeError("Treatment workload enrollment could not be verified.")


def start(docker, directory, args):
    if not args.backend_only and args.no_build:
        run(docker, "image", "inspect", FRONTEND_IMAGE, capture=True,
            operation="Locate the previously built frontend image")
    elif not args.backend_only:
        for file in ("Dockerfile", "nginx.conf"):
            if not (ROOT.parent / "frontend" / file).is_file():
                raise RuntimeError(f"frontend/{file} is missing. Integrate the frontend checkpoint or use --backend-only.")
    if args.initialize:
        initialize(docker, directory)
    compose_env(directory)
    validate_certificates(directory)
    if not args.backend_only:
        own_port = compose(docker, directory, "--profile", "browser", "ps", "--status", "running", "-q", "frontend",
                           capture=True)
        if not own_port:
            try:
                with socket.socket() as probe:
                    probe.bind(("127.0.0.1", FRONTEND_PORT))
            except OSError as error:
                raise RuntimeError(f"Port {FRONTEND_PORT} is occupied or unavailable. No unrelated service was stopped.") from error
    wait = ("--detach", "--wait", "--wait-timeout", "360")
    profile = () if args.backend_only else ("--profile", "browser")
    if not args.no_build:
        print("Building unified stack images with one concurrent Compose build.", flush=True)
        compose(docker, directory, *profile, "build")
    print("Starting Identity and verifying workload enrollment.", flush=True)
    compose(docker, directory, "up", *wait, "--no-build", "identity-service")
    try:
        verify_workloads(docker, directory, args.initialize or args.enroll_workloads)
    except RuntimeError as error:
        raise RuntimeError("Treatment workload enrollment is missing, revoked, or inconsistent. "
                           "Recover the expected credentials or explicitly enroll the local certificates.") from error
    if args.demo_permissions or args.demo_reporting:
        # Imported here because demo_guard builds on this module.
        import demo_guard
        compose(docker, directory, "up", *wait, "--no-build", "patient-service")
        if args.initialize:
            demo_guard.mark(docker, directory, args.disposable)
        if args.demo_permissions:
            demo_guard.grant(docker, directory, DEMO_GRANTS)
        if args.demo_reporting:
            demo_guard.grant(docker, directory, REPORT_GRANTS)
    print("Starting the remaining services and waiting for health checks.", flush=True)
    compose(docker, directory, *profile, "up", *wait, "--no-build")
    compose(docker, directory, *profile, "ps")
    print("DialyCore backend healthy." if args.backend_only else f"DialyCore is available at http://localhost:{FRONTEND_PORT}")


def main():
    # demo_guard imports "full_stack"; keep one module instance when run as a script.
    sys.modules.setdefault("full_stack", sys.modules[__name__])
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config-dir", type=Path, help="External local configuration directory")
    actions = parser.add_subparsers(dest="action", required=True)
    launch = actions.add_parser("start")
    launch.add_argument("--initialize", action="store_true", help="Generate new configuration for an empty project")
    launch.add_argument("--enroll-workloads", action="store_true", help="Enroll this directory's Treatment certificates")
    launch.add_argument("--demo-permissions", action="store_true", help="Opt in to limited synthetic clinical grants")
    launch.add_argument("--demo-reporting", action="store_true", help="Opt in to synthetic nurse Reporting grants")
    launch.add_argument("--disposable", action="store_true",
                        help="With --initialize in an isolated project, allow outage tests")
    launch.add_argument("--backend-only", action="store_true", help="Leave the browser service disabled")
    launch.add_argument("--no-build", action="store_true", help="Reuse the existing images")
    actions.add_parser("stop")
    passthrough = actions.add_parser("compose", help="Run a diagnostic or maintenance Compose command")
    passthrough.add_argument("args", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    try:
        directory = config_dir(args.config_dir)
        docker = tool("docker")
        local_docker(docker)
        if args.action == "start":
            start(docker, directory, args)
        elif args.action == "stop":
            compose(docker, directory, "--profile", "browser", "down")
        elif args.args:
            compose(docker, directory, "--profile", "browser", *args.args)
        else:
            parser.error("Supply a Compose command.")
    except (RuntimeError, OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
