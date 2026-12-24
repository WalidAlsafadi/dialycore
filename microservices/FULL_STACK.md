# Unified DialyCore deployment

Compose project `dialycore` runs 19 containers. Nginx serves the staff-mode React build at `http://localhost:3000` and proxies `/api/` to `http://gateway:8088` over `backplane`. Gateway uses Eureka for discovery, and the Spring services load settings from Config Server.

| Containers | Responsibility |
|---|---|
| `frontend` | Nginx serves React on container port 8080. Only `127.0.0.1:3000` is published. |
| `gateway`, `config-server`, `discovery-server` | Routing, externalized configuration and discovery. |
| `identity-service`, `patient-service`, `treatment-service`, `orders-service`, `scheduling-service`, `laboratory-service`, `audit-service` | Business services with independent databases. |
| `identity-db`, `patient-db`, `treatment-db`, `orders-db`, `scheduling-db`, `laboratory-db`, `audit-db` | Seven PostgreSQL 16 containers with private database networks and separate named volumes. |
| `reporting-service` | Stateless report composition with certificate-authenticated Central Audit acknowledgment. |

## Prerequisites

- Docker Desktop with Linux containers on Windows, or a local Linux Docker engine. Use Compose v2.40 or later. The unified overlay removes the fallback stack's host ports using Compose merge syntax. [Compose merge reference](https://docs.docker.com/reference/compose-file/merge/)
- Python 3.10 or later, OpenSSL, a JDK with `keytool`, and Bash for certificate generation. On Windows, Git for Windows provides Bash and OpenSSL. Set `JAVA_HOME` to the JDK directory if `keytool` is absent from PATH.
- The checkout needs the matching `frontend/Dockerfile` and `frontend/nginx.conf`. The Nginx contract listens on 8080, serves `/healthz` and resolves Gateway via Docker DNS. Use `--backend-only` until that frontend checkpoint is integrated.
- Budget roughly 6–8 GiB for Docker as a starting allocation. The 19 healthy containers used about 3.28 GiB combined in one Docker Desktop snapshot. Java heap caps remain the same. Compose builds one image at a time, reuses Maven and Docker layers, and can skip building on restart.
- Check `docker context show` and `docker ps`. Free port 3000 through the owner of any conflicting process. The startup script reports a conflict and leaves other projects alone.

## First startup and normal lifecycle

From the repository root in PowerShell:

```powershell
python microservices/scripts/full_stack.py start --initialize --demo-permissions
python microservices/scripts/full_stack.py stop
python microservices/scripts/full_stack.py start --no-build
```

Run `--initialize` only the first time. Omit `--demo-permissions` for the original staff grants. Append `--backend-only` on any startup that should omit the browser. Omit `--no-build` after code changes. The `start_full_stack.ps1` and `stop_full_stack.ps1` wrappers are available on systems whose PowerShell policy permits scripts. Bash and WSL can use `python3` in place of `python`. An independent WSL deployment uses its own configuration and must use the same Docker context across its own restarts.

If the frontend is in a separate worktree, build its published image once and use `--no-build` for the unified restart. From the integration checkout, with the frontend worktree next to it:

```powershell
python microservices/scripts/full_stack.py start --initialize --backend-only --demo-permissions
docker build --tag dialycore-frontend:latest ..\dialycore-claude\frontend
python microservices/scripts/full_stack.py start --no-build
```

Skip the first command when the backend has already been initialized and built. The usual start command builds the frontend from `../frontend` relative to the Compose files once both changes are in the same checkout.

The private configuration defaults to `%LOCALAPPDATA%\DialyCore` in Windows and `$XDG_CONFIG_HOME/DialyCore` or `~/.config/DialyCore` on Linux. Pass an external directory with `python microservices/scripts/full_stack.py --config-dir PATH start ...`. Initialization creates `stack.env`, a signing pair and workload PKI. It refuses to run when the directory exists or when project containers or volumes already exist. Recover missing files from the original private configuration. If initialization stopped before creating `stack.env` and before creating any project storage, move the incomplete directory to a private archive before retrying. If it stopped after writing the configuration but before enrolling workloads, retry with `--enroll-workloads` in place of `--initialize`.

Identity migrates and seeds its synthetic staff first. Bootstrap enrolls the Treatment Scheduling certificate for lookup and attendance, and a separate Treatment certificate for Audit ingestion. Ordinary restarts verify those enrollments. `--enroll-workloads` explicitly enrolls replacements and preserves revoked rows. Reporting uses a pinned Audit client certificate and the authenticated staff token. Audit is healthy before Reporting starts.

Shutdown removes the unified containers and networks and retains the seven named volumes. It leaves `dialycore-fe` and the separate academic fallback project alone.

## Demo accounts

Use `demo-nurse`, `demo-physician` or `demo-admin`. Read the matching `DEMO_*_PASSWORD` privately from `stack.env`. Keep configuration and backups outside Git. Local Docker administrators can inspect container configuration.

| Account | Optional persisted additions with `--demo-permissions` |
|---|---|
| `demo-nurse` | `scheduling.read`, `scheduling.book`, `scheduling.outcomes`, `scheduling.resources`, `orders.catalog.submit`, `laboratory.read`, `laboratory.create`, `laboratory.serology.read`, `laboratory.serology.create`, `laboratory.culture.read`, `laboratory.culture.create` |
| `demo-physician` | `orders.catalog.approve`, `laboratory.read`, `laboratory.correct`, `laboratory.serology.read`, `laboratory.serology.correct`, `laboratory.culture.read`, `laboratory.culture.correct` |
| `demo-admin` | No additional grants. |

Reporting defaults to unassigned. Explicit `--demo-reporting` grants only `demo-nurse` the `reporting.patient.read`, `reporting.unit.read` and `reporting.export` overrides. Owner permissions still apply. Both options retain existing explicit denies. Omitting an option on future startups leaves the stored overrides in place.

## Upgrading a deployment created before the synthetic marker

Rebuild and start so that Identity applies its new migration, then mark the deployment once after reviewing that it
holds synthetic data only. Until then, `--demo-permissions`, `--demo-reporting` and the demonstration scripts refuse
to write. [Synthetic environment guard](../docs/DEMO_DATA_AND_RBAC.md#synthetic-environment-guard)

```powershell
python microservices/scripts/full_stack.py start
```

```powershell
python microservices/scripts/demo_guard.py mark --local-demo
```

## Administration and audit

Sign in as `demo-admin` to change another account's permissions or activation. No role holds `audit.read`; grant it
on the Staff screen to the account that should review history. An existing deployment needs a rebuild so Identity
applies migration `V16`.

## Health and logs

```powershell
python microservices/scripts/full_stack.py compose ps
python microservices/scripts/full_stack.py compose logs --tail 100 gateway reporting-service audit-service
python microservices/scripts/full_stack.py compose exec -T gateway curl -fsS http://discovery-server:8761/eureka/apps
python microservices/scripts/full_stack.py compose exec -T gateway curl -fsS http://config-server:8888/patient-service/default
Invoke-WebRequest http://localhost:3000/healthz
```

Use `compose config --services` for inventory. Full rendered Compose configuration contains credentials and should stay out of diagnostic reports.

## Back up and restore

Run from Bash. In Git Bash for the Windows deployment, replace `python3` with `python`. Stop application services before dumping to reduce the chance of interservice changes during backups. Keep backups private and check that all seven commands completed.

```bash
stack() { python3 microservices/scripts/full_stack.py "$@"; }
umask 077
backup="$HOME/dialycore-backup-$(date +%Y%m%d-%H%M%S)"
mkdir -m 700 "$backup"
stack compose stop gateway identity-service patient-service treatment-service orders-service \
  scheduling-service laboratory-service audit-service reporting-service
for owner in patient treatment identity orders scheduling laboratory audit; do
  stack compose exec -T "$owner-db" pg_dump -Fc -U "dialycore_$owner" -d "dialycore_$owner" \
    > "$backup/$owner.dump" || break
done
```

Back up the entire private configuration directory separately. Resume with `stack start --no-build` and add `--backend-only` if appropriate. To restore, use **empty volumes on a separate local Docker engine or recovery machine**. Copy the original configuration and update the three absolute mount paths in `stack.env` if needed. Check out the matching application revision, use the same PostgreSQL major version, and restore only trusted archives. Verify all seven restores before starting services. [PostgreSQL restore reference](https://www.postgresql.org/docs/current/app-pgrestore.html)

```bash
stack compose up --wait patient-db treatment-db identity-db orders-db scheduling-db laboratory-db audit-db
for owner in patient treatment identity orders scheduling laboratory audit; do
  stack compose exec -T "$owner-db" pg_restore --exit-on-error --single-transaction \
    -U "dialycore_$owner" -d "dialycore_$owner" < "$backup/$owner.dump" || break
done
stack start
```

## Deliberate rotation

Schedule downtime and back up databases and configuration first. To rotate a database password, stop its consuming service and enter a new 48-character hex password at PostgreSQL's interactive prompt. Update the matching value in `stack.env` privately, then restart.

```powershell
python microservices/scripts/full_stack.py compose stop patient-service
python microservices/scripts/full_stack.py compose exec patient-db psql -X -U dialycore_patient -d dialycore_patient -c '\password dialycore_patient'
python microservices/scripts/full_stack.py start --no-build
```

Substitute the service, database and environment key for each owner. Laboratory uses `LAB_DB_PASSWORD`. Staff password rotation requires supervised Identity maintenance to update the selected synthetic account's bcrypt hash and revoke its device sessions, followed by updating the seed value. Existing accounts do not reread their passwords from `stack.env`. The application has no staff password-change flow.

For signing or workload rotation, stop the project. Set `config` to its private configuration path in Bash and stage replacements:

```bash
umask 077
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$config/private.next.pem"
openssl pkey -in "$config/private.next.pem" -pubout -out "$config/public.next.pem"
chmod 0444 "$config/private.next.pem" "$config/public.next.pem"
mkdir -m 700 "$config/workload.next"
bash microservices/scripts/prepare_workload_ci.sh "$config/workload.next" local
```

Archive the originals privately. Install the replacement signing pair together as `private.pem` and `public.pem`, then restart with `start --no-build` and sign in again. For workload rotation, install the replacement directory as `workload`, then use `start --no-build --enroll-workloads` so the CA, trust store and pinned peers change together. After confirming the replacement, revoke retired Treatment fingerprints in Identity by setting `workload_credential.revoked_at`. Local certificates expire after 365 days. Ordinary startup does not renew them.

## Verification scope and known gaps

This is an academic synthetic-data deployment. FastAPI mode and the academic fallback retain their own launch and storage. The production Nginx image was verified using the separately published frontend checkpoint. Reporting and patient-history screens, a dedicated prescription acknowledgment read API, an integrated staff directory and patient-specific ABAC remain pending. Reporting grants remain opt-in. [Implementation progress](../docs/IMPLEMENTATION_PROGRESS.md)
