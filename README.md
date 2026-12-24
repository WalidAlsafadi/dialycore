# DialyCore

Hemodialysis unit records and workflow management, built as Spring Boot microservices with a React staff client.

> [!IMPORTANT]
> This is an academic implementation that uses synthetic data only. It is not a certified medical device, gives no
> medical advice and makes no compliance or production-readiness claim.

Course project for Advanced Software Engineering (ICTS 6302), MSc IT, Islamic University of Gaza.

| Start here | |
|---|---|
| Run the full system | [Run it](#run-it) |
| Run the two-service academic minimum | [Academic guide](microservices/README.md) |
| Feature list and status | [Feature list](docs/FEATURE_LIST.md) |
| Demonstrate it | [Demonstration](docs/DEMONSTRATION.md) |

## Problem

A dialysis unit repeats the same treatment for the same patients several times a week. It has to coordinate room
capacity, physician prescriptions, nurse acknowledgment, per-session measurements, vascular access, medication and
laboratory history, and be able to show later who recorded what. Paper and spreadsheets lose that history and
overwrite corrections.

## Objectives

- Keep clinical history. Records are corrected by new versions or status changes, not deleted.
- Separate duties by permission: administration, physician and nurse actions are distinct.
- Give each service ownership of its own data, and communicate only through APIs.
- Stay reproducible on one laptop with Docker Compose.

## Features

- Patient registration, search, lifecycle status with history, conditions, allergies, surgeries, emergency contact
- Treatment sheets with revision checks, nurse sign-and-lock, complications, interventions and vascular access
- Versioned prescriptions with per-nurse acknowledgment; medication catalog, variants and orders
- Recurring schedules, room capacity with date overrides, missed, cancelled and rescheduled appointments
- Laboratory, viral serology and culture results with versioned corrections
- Patient and monthly unit reports that fail closed when audit cannot be recorded
- Staff sign-in with rotating refresh tokens, per-device revocation and throttling of failed attempts
- Administration of per-account permissions and account activation, and a searchable audit history

## Technology

| Area | Choice |
|---|---|
| Services | Java 21, Spring Boot 4.0.10, Spring Cloud 2025.1.5 |
| Platform | Spring Cloud Gateway, Config Server, Eureka |
| Data | PostgreSQL 16, one database per owning service, Flyway |
| Client | React 18, TypeScript, Vite, Tailwind CSS, served by Nginx |
| Delivery | Docker Compose, GitHub Actions |

## Architecture

```mermaid
flowchart LR
  B[Browser] --> N[Nginx and React<br/>127.0.0.1:3000]
  N -->|/api| G[API Gateway]
  G --> I[Identity] & P[Patient] & T[Treatment] & S[Scheduling] & O[Orders] & L[Laboratory] & R[Reporting]
  R -->|audit receipt| A[Audit]
  T -->|audit events| A
  G -->|search| A
```

| Service | Responsibility | Database |
|---|---|---|
| Identity | Accounts, roles, permission overrides, device sessions, workload certificates | `dialycore_identity` |
| Patient | Demographics, lifecycle, clinical background | `dialycore_patient` |
| Treatment | Treatment sheets, signature, session events, vascular access | `dialycore_treatment` |
| Scheduling | Rooms, capacity, recurrence, appointments | `dialycore_scheduling` |
| Orders | Prescriptions, acknowledgments, medication catalog and orders | `dialycore_orders` |
| Laboratory | Investigations, serology, cultures | `dialycore_laboratory` |
| Audit | Append-only central audit events | `dialycore_audit` |
| Reporting | Read-only composition through owner APIs | none |

Details: [architecture](docs/ARCHITECTURE.md), [database design](docs/DATABASE_DESIGN.md),
[API](docs/API_DOCUMENTATION.md), [security](docs/SECURITY.md).

## Service communication

- The browser reaches only Nginx, which forwards `/api/` to the Gateway. The Gateway finds services through Eureka,
  and services load their settings from the Config Server.
- Services call each other over REST and keep no foreign keys across databases. For example, Treatment confirms a
  patient with the Patient service before saving a session.
- Treatment delivers its audit events to Audit through an outbox with retries. Reporting waits for Audit to record a
  report before returning it.
- Calls that carry service authority use mutual TLS with enrolled certificates.

## Authentication and authorization

Identity issues five-minute RS256 access tokens and rotating refresh tokens tied to a device session of up to
eight hours. Every business service re-reads the caller's current permissions on each request, so revocation and
permission changes apply immediately. Permissions come from roles plus per-account overrides, and an explicit deny
wins. The system administrator has no clinical permission.

## Run it

Prerequisites: Docker Desktop with Linux containers (or Docker Engine) with Compose v2.40 or later, about 8 GiB of
memory for Docker, Python 3.10 or later, OpenSSL, a JDK with `keytool`, and Bash. On Windows, Git for Windows
provides Bash and OpenSSL.

First start, from the repository root:

```powershell
python microservices/scripts/full_stack.py start --initialize --demo-permissions
```

Then open `http://localhost:3000`. Initialization generates passwords, signing keys and certificates into a private
directory outside the repository (`%LOCALAPPDATA%\DialyCore`, or `~/.config/DialyCore` on Linux). No environment
file needs to be written by hand. Stop and restart with:

```powershell
python microservices/scripts/full_stack.py stop
```

```powershell
python microservices/scripts/full_stack.py start --no-build
```

See [deployment](docs/DEPLOYMENT.md) for upgrades, backup and troubleshooting.

The academic minimum (Gateway, Config Server, Eureka, Patient, Treatment and two databases) needs only Docker:

```powershell
docker compose -f microservices/compose.yml up --build --wait --wait-timeout 240
```

```powershell
python microservices/scripts/demo.py
```

## Synthetic demonstration accounts

| Account | Role |
|---|---|
| `demo-nurse` | Nurse |
| `demo-physician` | Physician |
| `demo-admin` | System administrator (identity only) |

Passwords are generated per deployment. Read `DEMO_NURSE_PASSWORD`, `DEMO_PHYSICIAN_PASSWORD` and
`DEMO_ADMIN_PASSWORD` privately from `stack.env` in the configuration directory.

## Demonstration data

[Demo data and permissions](docs/DEMO_DATA_AND_RBAC.md) seeds 32 fictional patients through the real APIs and
adds the clinical grants. All names, identifiers and clinical values are generated; none comes from a real person or
facility. The [walkthrough](docs/DEMONSTRATION.md) lists what to show.

## Tests

[Testing](docs/TESTING.md) lists every command. The short version:

```powershell
mvn -B -ntp -f microservices/pom.xml verify
```

```powershell
python -B -m unittest discover -s microservices/scripts -p "test_*.py"
```

## Known limitations

- Administrators can change permissions and activate accounts, but cannot create accounts or reset passwords.
- Only Treatment changes and sensitive reads, Reporting reads and audit searches reach the central audit store;
  other services keep their audit records locally.
- No patient-specific access control, MFA or idle sign-out.
- No TLS between the browser and Nginx. The deployment is bound to loopback.
- Patient reactivation, medication administration records, dialysis adequacy and server-side PDF are not built.
- FHIR alignment is a future objective.

## Future improvements

- Central audit delivery from every service, with export and integrity verification.
- Account creation, password reset, MFA and patient-specific access rules.
- A reviewed patient reactivation workflow.
- Medication administration records, dialysis adequacy and server-side PDF output.
- HL7 FHIR resources at the integration boundary.

## Repository layout

[Repository structure](REPO_STRUCTURE.md). The earlier FastAPI application and its
[public read-only demo](https://dialycore.vercel.app) are described in [docs/LEGACY_APPLICATION.md](docs/LEGACY_APPLICATION.md).

## Privacy and public-release policy

Real patient or staff data is prohibited in this repository. Do not submit databases, spreadsheets, exports, environment files, clinical notes, logs, screenshots, identifiers, credentials, or metadata sourced from a healthcare environment. Do not contribute row-level data described as anonymized or de-identified. Use independently authored synthetic fixtures only.

Before every release, run:

```powershell
python scripts/public_release_check.py
```

The scanner reports safe path/reason labels without printing matched file contents. See [SECURITY.md](SECURITY.md) for private reporting guidance.

Do not change the visibility of a repository whose history may contain private files.

## Contributing

Issues and pull requests are welcome. Good first areas include test coverage, accessibility, documentation, localization, UI consistency, and safe deployment tooling. Clinical-workflow changes should explain their domain basis and must never include real records.

Read [CONTRIBUTING.md](CONTRIBUTING.md) and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) before contributing.

## License

DialyCore is free to use, copy, modify, and distribute under the [MIT License](LICENSE). Attribution and the license notice must be retained as described in the license.
