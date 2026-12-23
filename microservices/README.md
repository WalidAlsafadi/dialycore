# DialyCore Phase 3 microservices

This submission adds an isolated Spring Boot stack for Patient Management and Dialysis Treatment. The original React, FastAPI, and SQLite application and its deployment continue to run independently. Use the API and demonstration script to exercise the Spring stack. The existing React frontend has no routing to these Spring services.

## Run the demonstration

For the persistent staff deployment with all Spring services and the Nginx frontend overlay, see [Unified DialyCore deployment](FULL_STACK.md).

Use Docker Desktop with Linux containers and Compose v2. Python 3.10 or newer runs the demonstration script. Run commands from the repository root in PowerShell, Bash, or another shell with Docker on its path.

```sh
docker compose -f microservices/compose.yml up --build --wait --wait-timeout 240
docker compose -f microservices/compose.yml ps
python microservices/scripts/demo.py
```

Use `python3` if that is the Python executable on your machine. The script waits for discovery and both gateway routes, checks server-supplied configuration, creates and reads a synthetic patient, and verifies identifier validation and uniqueness. It creates both a planned and a performed session, checks the response from the patient lookup, rejects a session for an unknown patient UUID, and queries each PostgreSQL container to verify data ownership. Each run generates fresh synthetic identifiers.

Stop the stack with `docker compose -f microservices/compose.yml down`. Both named volumes persist across ordinary shutdown and restart. The databases and business-service ports stay inside Compose. Gateway at `127.0.0.1:8088`, Eureka at `127.0.0.1:8761`, and Config Server at `127.0.0.1:8888` are accessible only on the local host. Use synthetic data only. This stack intentionally has local demonstration credentials and no clinical authentication, and is unsuitable for public hosting or real patient records.

To build and run automated Java tests outside Docker, use a JDK 21 or later and Maven 3.9.

```sh
mvn -B -ntp -f microservices/pom.xml verify
```

The Maven reactor packages all five Spring applications. The Java tests exercise Patient and Treatment HTTP contracts and Treatment?s REST client in isolation. The demo exercises the live infrastructure and databases. The Phase 3 GitHub Actions workflow runs both checks and builds the Compose stack on a Linux runner. The pinned releases are Java 21, Spring Boot 4.0.10, and Spring Cloud 2025.1.5. [Spring Cloud release compatibility](https://docs.spring.io/spring-cloud-release/reference/2025.1/index.html)

## Architecture

### Optional staff-authenticated stack

The default commands above launch the academic fallback. Launch the staff stack under the separate `dialycore-staff` Compose project. Stop the fallback first so its loopback ports are available. The two projects use distinct named volumes.

Supply distinct synthetic passwords via `IDENTITY_DB_PASSWORD`, `DEMO_NURSE_PASSWORD`, `DEMO_PHYSICIAN_PASSWORD`, and `DEMO_ADMIN_PASSWORD`. Keep signing material outside the checkout. Set `STAFF_PRIVATE_KEY_FILE` and `STAFF_PUBLIC_KEY_FILE` to absolute paths for matching PKCS#8 private and X.509 public PEM files readable by the container user. For example, generate them in a private temporary directory with `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048` and `openssl pkey -pubout`. The CI script shows a complete isolated setup in [run_staff_ci.sh](scripts/run_staff_ci.sh).

On Windows with OpenSSL on your path, this PowerShell block prepares a fresh presentation session without writing keys or passwords into the checkout. Use the same environment and generated files to restart that Compose project.

```powershell
$staffDir = Join-Path ([IO.Path]::GetTempPath()) ('dialycore-staff-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $staffDir | Out-Null
$env:STAFF_PRIVATE_KEY_FILE = Join-Path $staffDir 'private.pem'
$env:STAFF_PUBLIC_KEY_FILE = Join-Path $staffDir 'public.pem'
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out $env:STAFF_PRIVATE_KEY_FILE
openssl pkey -in $env:STAFF_PRIVATE_KEY_FILE -pubout -out $env:STAFF_PUBLIC_KEY_FILE
$env:IDENTITY_DB_PASSWORD = openssl rand -hex 24
$env:DEMO_NURSE_PASSWORD = openssl rand -hex 24
$env:DEMO_PHYSICIAN_PASSWORD = openssl rand -hex 24
$env:DEMO_ADMIN_PASSWORD = openssl rand -hex 24
```

```powershell
docker compose -f microservices/compose.yml -f microservices/compose.staff.yml -p dialycore-staff up --build --wait --wait-timeout 240
python microservices/scripts/staff_demo.py
docker compose -f microservices/compose.yml -f microservices/compose.staff.yml -p dialycore-staff down
```

Identity owns its PostgreSQL database and Flyway migrations. Its synthetic profile seeds accounts on first startup, so reuse the original demo passwords when restarting an existing volume. Gateway validates access tokens on Patient and Treatment routes. Both services recheck current session and permissions against Identity after local signature validation. Treatment forwards the verified bearer token to Patient's internal REST lookup.

| Method and Gateway path | Result |
|---|---|
| `POST /api/identity/login` | Submit `username`, `password`, and `deviceLabel` to get a five-minute access token, a refresh token, and staff profile. Seed usernames are `demo-nurse`, `demo-physician`, and `demo-admin`. |
| `POST /api/identity/refresh` | Submit `refreshToken` to rotate the credential within the original eight-hour session. The previous refresh token expires upon use. |
| `GET /api/identity/me` | Read the current staff profile and effective permissions using a bearer token. |
| `GET /api/identity/sessions` | Read up to 100 of the caller's device sessions. |
| `POST /api/identity/sessions/{id}/revoke` | Revoke a caller-owned device session and invalidate its future requests. |

The synthetic role grants are in the [Identity migration](identity-service/src/main/resources/db/migration/V1__staff_identity.sql). The staff demo exercises current permissions, scope separation, token rotation, revocation, local Identity audit events, and a protected Treatment-to-Patient call.

For the browser workflow, start Vite with `npm --prefix frontend run dev -- --mode staff` and open `http://127.0.0.1:3000`. The staff mode uses the Vite loopback proxy to route every API request to the staff Gateway. Sign in as the synthetic nurse, search for or register a patient, open a new treatment sheet, enter actual times and measurements, save, then sign and lock the saved sheet. The default frontend mode uses the original FastAPI routes.

| Method and Gateway path | Treatment sheet behavior |
|---|---|
| `POST /api/treatment-sheets` | Verify the patient through REST and create a draft. |
| `GET /api/treatment-sheets?patientId={id}` | List a patient's clinical sheets with pagination. |
| `GET /api/treatment-sheets/{id}` | Retrieve the saved revision, measurements and signature. |
| `PUT /api/treatment-sheets/{id}` | Save measurements and valid state changes with the current `revision`. Return `409` for stale or locked writes. |
| `POST /api/treatment-sheets/{id}/sign` | Sign and lock a completed or early-terminated sheet using the current revision and authenticated nurse. |

Treatment migrates its schema with Flyway and retains the P0 records. The three sheet writes record source-local audit events in the same transaction. Orders, Scheduling, post-signature amendments, and central audit collection are separate milestones. Refer to [the extended scope](../docs/PHASE3_FULL_IMPLEMENTATION_SPEC.md) and [the progress record](../docs/IMPLEMENTATION_PROGRESS.md).

### Optional Clinical Orders checkpoint

Use the staff key and password environment above, set `ORDERS_DB_PASSWORD` to a generated synthetic PostgreSQL password, and start a separate Compose project. Stop any other DialyCore project using ports 8088, 8888, and 8761 before starting.

```powershell
$env:ORDERS_DB_PASSWORD = openssl rand -hex 24
$files = @('-f', 'microservices/compose.yml', '-f', 'microservices/compose.staff.yml',
           '-f', 'microservices/compose.orders.yml', '-p', 'dialycore-orders')
docker compose @files up --build --wait --wait-timeout 240
python -B microservices/scripts/orders_demo.py
docker compose @files down
```

- Physicians create drafts at `POST /api/prescriptions`, using an `Idempotency-Key` UUID and a patient UUID. Passing the existing `prescriptionId` creates a new draft version under that prescription.
- Physicians issue with `POST /api/prescriptions/{versionId}/issue`. Issuing a replacement preserves prior settings and marks the previous issued version superseded. Physicians can discontinue an issued version. Nurses acknowledge one specific issued version with `POST /api/prescriptions/{versionId}/acknowledgments`. Acknowledgment leaves the global status ISSUED.
- `GET /api/prescriptions?patientId={id}`, `GET /api/prescriptions/{versionId}`, and `POST /api/prescriptions/{versionId}/discontinue` are **proposed route names** for the approved history, read and discontinuation behaviors. Orders owns the records and uses local transactional outbox events. The internal version lookup stays off Gateway.
- In the Orders overlay, Treatment requires a UUID `Idempotency-Key` on draft creation. A start requires an active patient and an issued version acknowledged by the calling nurse. Include `prescriptionVersionId` on the update to IN_PROGRESS. Treatment retains the version and approved settings locally. The earlier staff Compose profile still supports its existing browser workflow.

The Orders overlay currently has API demonstration coverage. Staff browser Orders controls, Scheduling and Vascular Access source validation, authorized emergency exceptions, and central outbox delivery remain separate work. Existing Patient records with no lifecycle status remain unclassified and are ineligible in the Orders overlay until their status is established. New registrations default to ACTIVE.

The same Orders service owns the medication catalog and patient medication courses. Use `GET /api/medications/variants?search=...` to search by medication name, strength and formulation. Select the returned variant UUID programmatically. Product strength, prescribed dose, and optional units per dose are stored separately. Creating a course requires an active catalog variant and a UUID idempotency key. Ordered medications and actual administrations have separate ownership.

| Flow | Gateway API |
|---|---|
| Search approved catalog and variants | `GET /api/medications`, `GET /api/medications/variants` |
| Submit a medication or variant for catalog approval | `POST /api/medications`, `POST /api/medications/{id}/variants` |
| Activate or deactivate catalog entries | `POST /api/medications/{id}/activation`, `POST /api/medications/variants/{id}/activation` |
| Create a course and retain history | `POST /api/medication-orders`, `GET /api/medication-orders?patientId={id}`, `GET /api/medication-orders/{id}` |
| End a course early or record an authorized replacement | `POST /api/medication-orders/{id}/discontinue`, `POST /api/medication-orders/{id}/substitutions` and `GET /api/medication-orders/{id}/substitutions` |

The routes beyond the named contract examples and the displayed medication course codes `PRESCRIBED` and `DISCONTINUED` are **proposed API encodings** of the approved behaviors. Course completion and any automatic effect of a substitution on the original course await a policy decision. The substitution stores both order references, reason, and physician without changing either course. A physician can explicitly stop an order with a reason.

Catalog submission and approval require separate proposed authorities, `orders.catalog.submit` and `orders.catalog.approve`. Synthetic roles receive neither by default. The Linux medication test assigns them only to designated actors in disposable CI Identity data. The deployment owner still needs to approve catalog authority assignments. No catalog approval or hospital policy is inferred from the staff role.

### Optional Scheduling checkpoint

Use the staff and Orders environment above. Set `SCHEDULING_DB_PASSWORD` to a generated synthetic database password and add `-f microservices/compose.scheduling.yml` after the Orders overlay and before the project flag. Run `docker compose @files up --build --wait --wait-timeout 240` with that file list. Scheduling PostgreSQL and the service port remain private. The Linux CI script runs `scheduling_demo.py` with designated grants and synthetic fixture data in its disposable project.

| Operation | Proposed Gateway route | Authority |
|---|---|---|
| Create or read rooms | `POST /api/schedule-rooms`, `GET /api/schedule-rooms[/{id}]` | `scheduling.resources` for creation, `scheduling.read` for reads |
| Append or read dated capacity overrides | `POST /api/schedule-rooms/{id}/capacity-overrides`, `GET /api/schedule-rooms/{id}/capacity-overrides?date=YYYY-MM-DD` | Resources for writes, read for reads |
| Create a recurring version or read history | `POST /api/recurring-schedules`, `GET /api/recurring-schedules?patientId={id}`, `GET /api/recurring-schedules/{id}` | `scheduling.book` for creation, read for reads |
| Book or read occurrences | `POST /api/schedule-occurrences`, `GET /api/schedule-occurrences?patientId={id}`, `GET /api/schedule-occurrences/{id}` | Book for creation, read for reads |
| Record attendance, absence or cancellation | `PATCH /api/schedule-occurrences/{id}/status` | `scheduling.outcomes` |
| Explicitly reschedule or read exception history | `POST /api/schedule-exceptions`, `GET /api/schedule-exceptions?occurrenceId={id}`, `GET /api/schedule-exceptions/{id}` | Book for rescheduling, read for reads |

Writes take a UUID `Idempotency-Key`. Plans, bookings, and replacements also require the caller to pass Patient Service's protected eligibility lookup. The private occurrence lookup uses the Treatment workload identity described below. No staff Scheduling grants are seeded. The demo grants do not establish hospital role or patient-scope policy.

An occurrence is explicitly booked for a date using an applicable slot, or using a patient, room, date and period for an ad hoc appointment. Periods are opaque case-insensitive codes. A capacity drop is recorded with a reason and a `capacityConflict` flag if it is below the current reservation count. Only an explicit rescheduling request creates a replacement for a missed appointment.

The initial recurring-version API encodes open and superseded versions as `OPEN` and `SUPERSEDED`. A future-effective revision requires the latest schedule ID and a reason. It replaces eligible materialized dates, records removed slots as cancellations, and rejects ambiguous period moves. A transaction preserves the previous plan and bookings if revised capacity is unavailable. New dates or weekdays require explicit materialization. Recurrence cutoff uses `SCHEDULING_ZONE`, which defaults to UTC for synthetic verification. The operational timezone, planning horizon, window for outcomes, permanent room activation workflow, and approved cause codes remain policy decisions.

#### Private Treatment workload lookup

Add `compose.workload.yml` after the Scheduling overlay to enable the private TLS listeners. `WORKLOAD_PKI_DIR` points to a private directory outside the checkout. Provide distinct Identity and Scheduling server certificates and keys for `identity-service` and `scheduling-service`, a Treatment client certificate and key, a trusted CA PEM, and a public-CA PKCS#12 trust store. The filenames and mounts are in the overlay. `prepare_workload_ci.sh` generates synthetic one-day material for the disposable Linux job.

Enroll the Treatment certificate through the authorized Identity database provisioning process. Insert its base64url SHA-256 DER certificate thumbprint into `workload_credential.certificate_thumbprint` with `workload_id = 'treatment-service'`. A new certificate can be enrolled before retiring the previous credential. Set `revoked_at` on the old row to revoke it. Identity retains registration history and checks revocation on access as well as issuance.

The workload obtains a certificate-bound 60-second access token from `POST https://identity-service:8443/internal/workload-token`. It presents its client certificate and the token to `GET https://scheduling-service:8445/internal/schedule-occurrences/{id}`. The lookup returns the occurrence UUID, patient UUID, date, period, and status. The workload token can only serve this lookup and its internal status verification. Neither endpoint is exposed through Gateway.

In the workload overlay, provide `scheduleOccurrenceId` when creating or updating a Treatment draft to link a same-patient `SCHEDULED` appointment. Once stored, the reference cannot be replaced through the Treatment API. Starting a linked draft checks the appointment again alongside Patient eligibility and the prescription acknowledged by the initiating nurse. Unlinked drafts remain available.

#### Attendance confirmation after Treatment start

An authorized Identity operator enrolls the existing Treatment certificate for attendance by inserting its thumbprint and the exact `scheduling.attendance.confirm` scope into `workload_credential_scope`. This grant is separate from lookup. The private attendance issuer returns only the attendance scope, and the previous issuer still returns only the lookup scope. Removing the grant or revoking the credential invalidates attendance access.

The overlay also expects a Treatment server certificate with SAN `treatment-service` in `treatment-attendance.crt` and `treatment-attendance.key`, and a Scheduling client certificate in `scheduling-attendance.crt` and `scheduling-attendance.key`. The shared fixture script provisions these files for Linux CI. Mount only the public Scheduling client certificate into Treatment to pin access to the private committed-event lookup. Signing keys and certificate private keys stay outside the repository.

The linked start queues a dedicated delivery in the Treatment database. Scheduling separately verifies the committed source event and changes only a `SCHEDULED` appointment to `ATTENDED`. Staff with Treatment read access can inspect progress at `GET /api/treatment-sheets/{id}/attendance-delivery`. A conflict retains the current appointment status and exposes its reason. Network or authentication failures are retried up to eight attempts. The delivery record and existing Audit outboxes have independent state.

### Patient lifecycle and clinical records

The staff overlays expose `GET/PATCH /api/patients/{id}/status` and `GET /api/patients/{id}/status-history`. The proposed lifecycle permission codes are `patient.lifecycle.read` and `patient.lifecycle.write`. Status changes require a reason. For `DIALYSIS_DISCONTINUED`, submit one of `KIDNEY_TRANSPLANTATION`, `RECOVERY`, `ANOTHER_MODALITY` or `OTHER` as `discontinuationReason`. An unclassified legacy record can be classified through an authorized change. Reactivation and reversal of a deceased status require their separate approved workflows.

The clinical endpoints under `/api/patients/{id}` are `/medical-conditions`, `/allergies`, `/surgery-history`, and `/emergency-contact`. Each has read and create operations. Creates require a UUID `Idempotency-Key` so an identical retry reuses the saved record. The condition status can be updated at `PATCH /medical-conditions/{conditionId}`, and the existing contact can be replaced in place using `PUT /emergency-contact`. `GET/PATCH /allergy-status` distinguishes an explicit `NO_KNOWN_ALLERGIES` declaration from `UNKNOWN`. Positive allergy entries establish `KNOWN_ALLERGIES`. The proposed permissions `patient.clinical.read` and `patient.clinical.write` are independent of demographic access.

The deployment owner assigns lifecycle and clinical grants. The Linux demo gives the existing synthetic nurse explicit grants inside the disposable Identity database. Patient records and audit outbox events are persisted together in the Patient database. Lifecycle changes preserve historical access and existing appointments.

### Academic fallback topology

```mermaid
flowchart LR
    Web["Local API client"] --> Gateway["Spring Cloud Gateway"]
    Gateway -->|REST via Eureka| Patient["Patient Service"]
    Gateway -->|REST via Eureka| Treatment["Treatment Service"]
    Treatment -->|REST patient lookup via Eureka| Patient
    Config["Spring Cloud Config Server"] -. configuration .-> Eureka["Eureka Registry"]
    Config -. configuration .-> Gateway
    Config -. configuration .-> Patient
    Config -. configuration .-> Treatment
    Gateway -. registration and discovery .-> Eureka
    Patient -. registration .-> Eureka
    Treatment -. registration and discovery .-> Eureka
    Patient --> PatientDb[("Patient PostgreSQL")]
    Treatment --> TreatmentDb[("Treatment PostgreSQL")]
```

Config Server uses the native file backend. Compose mounts the versioned YAML configuration read-only from [the configuration repository](config-server/src/main/resources/config-repository). Client startup requires Config Server. Compose waits for the configuration endpoint, the registry, the appropriate PostgreSQL instance, and service readiness before starting downstream containers. Kubernetes and external Spring infrastructure are outside this milestone. Eureka supplies instance locations to both Gateway and the Treatment REST client. Each database runs in its own container, on a dedicated network with only its owning service, and has its own credentials and named volume.

The broader design has eight business services.

| Service | Milestone | Proposed responsibility |
|---|---|---|
| Identity | Planned | Staff accounts, authentication, roles, and stable actor identities |
| Patient Management | Implemented minimum | Registry, internal UUID and external identifiers, demographics. The full design includes the approved lifecycle and discontinuation reasons, emergency contacts, structured general medical history, status history, and patient merging. |
| Dialysis Treatment | Implemented minimum | Planned and performed session records, patient validation by REST. The full design includes clinical observations and structured actual-session exceptions. |
| Orders and Medication | Planned | Dialysis orders, prescriptions, and medication workflow |
| Scheduling and Resources | Implemented opt-in first checkpoint | Room capacity, recurring schedule versions, dated appointments, explicit exceptions, and protected occurrence lookup. |
| Laboratory and Diagnostics | Planned | Labs, analyses, culture, and serology |
| Reporting and Analytics | Planned | Historical patient reports. Role-specific dashboards are deferred. |
| Clinical Audit | Planned | Append-only clinical trace and the approved audit access model |

The only runtime business integration in this milestone is synchronous REST. Events with the Outbox pattern and HL7 FHIR compatibility remain architecture considerations. Neither clinical audit, staff attribution, lifecycle transitions, nor historical reporting are provided by the Spring demo. The milestone omits the patient status field until the approved status values and transitions can be applied together. The two domain APIs have no update or delete operation. Staff names are not accepted as clinical attribution.

### Data ownership

| Store | Schema |
|---|---|
| Patient PostgreSQL, `dialycore_patient` | `patients` with a UUID primary key, first/middle/last names, date of birth, gender, hospital patient number, government ID, optional blood group, and created/updated timestamps. PostgreSQL enforces separate unique constraints on the two external identifiers. |
| Treatment PostgreSQL, `dialycore_treatment` | `dialysis_sessions` with its own UUID primary key, indexed patient UUID, session kind, planned timestamp, actual start and end, and created timestamp. A check constraint enforces timing according to kind. The patient UUID is an ordinary column with no cross-database foreign key. |

Each owner initializes its own schema from service-local SQL. Treatment's Flyway migration handles demonstration databases that already contain P0 sessions. The import from the original SQLite database is outside this milestone. Treatment stores the patient UUID. Its P0 create response returns the synthetic hospital number from the live lookup in the `X-Verified-Patient-Number` header, which the demonstration script checks.

### Treatment create sequence

```mermaid
sequenceDiagram
    participant Caller as Local demo client
    participant Gateway
    participant Registry as Eureka
    participant Treatment as Treatment Service
    participant Patient as Patient Service
    participant PDB as Patient PostgreSQL
    participant TDB as Treatment PostgreSQL
    Caller->>Gateway: POST /api/dialysis-sessions
    Gateway->>Registry: Resolve treatment-service from registry cache
    Gateway->>Treatment: Forward create request
    Treatment->>Treatment: Validate session timing
    Treatment->>Registry: Resolve patient-service from registry cache
    Treatment->>Patient: GET /internal/patients/{uuid}
    Patient->>PDB: Select UUID and synthetic hospital number
    alt Patient exists
        PDB-->>Patient: Patient reference
        Patient-->>Treatment: 200 with UUID and hospital number
        Treatment->>TDB: Insert session with patient UUID
        Treatment-->>Caller: 201 via Gateway
    else Patient missing
        Patient-->>Treatment: 404
        Treatment-->>Caller: 422 via Gateway
    else Patient lookup unavailable
        Treatment-->>Caller: 503 via Gateway
    end
```

## REST examples

All public demo API paths in this table are exposed by Gateway at `http://127.0.0.1:8088`. Patient?s internal lookup is available only inside the stack.

| Method and path | Result |
|---|---|
| `POST /api/patients` | `201` with patient, UUID, and `Location`. The API requires first and last names, a past birth date, gender, a hospital number in `DEMO-HOSP-000001` format, and a government ID in `DEMO-GOV-00000001` format. Middle name and blood group are optional. Invalid input yields `400`; duplicate identifiers yield `409`. |
| `GET /api/patients/{id}` | Patient or `404`. |
| `GET /api/patients?search=Testpatient&limit=25&offset=0` | Paged list. Search matches a name substring or a full external identifier, ignoring case. Limit range is 1 through 100. |
| `POST /api/dialysis-sessions` | `201` with session, its `Location`, and the verified synthetic hospital number. `PLANNED` requires a planned start and no actual times. `PERFORMED` requires a start and a later end and can carry a planned start. Invalid data yields `400`, an unknown patient yields `422`, and an unavailable lookup yields `503`. |
| `GET /api/dialysis-sessions/{id}` | Session or `404`. |
| `GET /api/dialysis-sessions?patientId={id}&limit=25&offset=0` | Paged sessions recorded for that UUID, including an empty list when there are none. |

For a manual walkthrough in PowerShell, use fresh synthetic numbers if your volume already contains the example pair.

```powershell
$gateway = 'http://127.0.0.1:8088'
$patient = Invoke-RestMethod -Method Post -Uri "$gateway/api/patients" -ContentType 'application/json' -Body (@{
  firstName = 'Demo'; lastName = 'Testpatient'; dateOfBirth = '1980-04-07'
  gender = 'UNKNOWN'; hospitalPatientNumber = 'DEMO-HOSP-120001'; governmentId = 'DEMO-GOV-12000001'
} | ConvertTo-Json)
Invoke-RestMethod "$gateway/api/patients/$($patient.patientId)"

$sessionResponse = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$gateway/api/dialysis-sessions" -ContentType 'application/json' -Body (@{
  patientId = $patient.patientId; kind = 'PERFORMED'; plannedStartAt = '2026-07-08T08:00:00Z'
  startedAt = '2026-07-08T08:15:00Z'; endedAt = '2026-07-08T12:15:00Z'
} | ConvertTo-Json)
$sessionResponse.Headers['X-Verified-Patient-Number']
$session = $sessionResponse.Content | ConvertFrom-Json
Invoke-RestMethod "$gateway/api/dialysis-sessions/$($session.sessionId)"
Invoke-RestMethod "$gateway/api/dialysis-sessions?patientId=$($patient.patientId)"
```

## University video walkthrough

1. Show this directory, the dedicated implementation branch, and the architecture diagram. Identify the separate original application.
2. Launch the stack with the Compose command and show the seven running containers in Docker Desktop.
3. Open `http://127.0.0.1:8888/patient-service/default` and point out the externalized page size and datasource configuration. Open `http://127.0.0.1:8761` and show the registrations for Gateway, Patient Service, and Treatment Service.
4. Run the demonstration script or use the PowerShell examples to create and retrieve a patient and a session through Gateway. Show the verified patient number and the unknown-patient rejection from the script.
5. Show the two PostgreSQL checks at the end of the script. The Patient database contains the patient row, and the Treatment database contains the session and its patient UUID. Show the planned/performed distinction and summarize the remaining services and security boundaries.
