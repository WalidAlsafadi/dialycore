# DialyCore implementation progress

## Automatic attendance from linked Treatment starts, 22 December 2026

**Implemented.** A successful linked Treatment `DRAFT → IN_PROGRESS` transition inserts a durable attendance row in the same PostgreSQL transaction as its existing clinical outbox entry. A separate worker delivers the event using a certificate-bound token scoped only to `scheduling.attendance.confirm`. Identity grants that scope independently for enrolled credentials. The previous issuance route still issues lookup-only tokens.

**Verification of the start.** Scheduling validates the workload token, certificate binding and active grant, then retrieves the committed event from the Treatment owner over an internal TLS connection using a pinned Scheduling client certificate. It checks the full event tuple, including occurrence, patient, Treatment session and initiating nurse UUID. It serializes the change with existing Scheduling outcome writes and accepts only `SCHEDULED → ATTENDED`. Its receipt makes identical replays harmless, and unique confirmed receipt indexes prevent a second confirmation for an occurrence or Treatment session. Scheduling records the technical workload and the initiating nurse in its own audit outbox.

**Failures and scope.** Staff with Treatment read access can inspect the delivery at `GET /api/treatment-sheets/{id}/attendance-delivery`. A conflicting Scheduling outcome stays intact and the delivery records the conflict reason. Transient failures retry with a bounded backoff and an eight-attempt limit. Exhaustion remains visible as a failed delivery for staff resolution. Workers lease pending rows so a crashed worker can be recovered. DRAFTs and unlinked sessions create no attendance event. Completing or terminating a Treatment leaves attendance intact. Neither worker updates clinical Audit delivery state. The internal routes are implementation contracts for this approved increment. No conflict-correction workflow or Scheduling screen is included.

**Local verification.** On Windows the full Maven reactor passed 43 tests with zero failures, errors, or skips, including the three delivery-worker tests and the distinct attendance decoder test. All nine legacy FastAPI tests passed on disposable SQLite in 45.38 seconds with one Starlette deprecation warning. Frontend typecheck, both Vite builds, Python and shell syntax, whitespace, and public-release scans passed. The Linux Compose workflow verifies the live receipt, retry and permission paths.

**Native verification.** Compose v2.40.3 validated all five files. Windows OpenSSL strict validation passed for the five synthetic client and server leaves. Packaged Treatment, Scheduling and Identity with native PostgreSQL and a local discovery fixture delivered a seeded committed event through the mTLS source callback. Scheduling marked the eligible occurrence attended, retained the cancelled occurrence with a `CONFLICT` receipt, and recorded the nurse UUID in its Audit outbox. The native fixture seeded the start event directly, so the Linux staff workflow verifies enqueueing through the actual Treatment transition.

**First Linux run.** At `2898c11`, Maven, P0, staff REST and Chrome, Orders, and Medications passed. A linked start was delivered and its appointment became ATTENDED. The test then stopped because the unauthorized source callback did not return the harness's assumed `403`. The follow-up checks for `401` or `403` and reports any unexpected status. [First Linux run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51059207073)

## Treatment → Scheduling verified linkage, 22 December 2026

**Implemented.** In the workload overlay, staff can link an occurrence when creating or editing a draft. A supplied occurrence may also be attached when starting an unlinked draft. Treatment verifies the staff-authorized Patient reference, obtains a fresh certificate-bound token from discovered Identity, and calls the private Scheduling TLS endpoint on the discovered workload port. It accepts only a same-patient `SCHEDULED` occurrence. Starting a linked draft rechecks the stored reference alongside the active Patient and issued prescription acknowledged by the caller. Workload credentials carry no staff identity or patient-specific ABAC.

**Persistence and errors.** A stored occurrence reference is immutable through the sheet API. PostgreSQL continues to enforce uniqueness across actual sheets. V5 records the original optional occurrence in the creation idempotency record so a replay returns the original session without a second booking check. A mismatched, missing, or ineligible occurrence yields `422`. Duplicate links and attempts to replace a link yield `409`. Failed authentication, unavailable Scheduling, and an unusable upstream response yield `503`. A failed check leaves the draft unchanged. Appointment status and recurring schedules remain Scheduling-owned. The cross-service check is a read before the Treatment transaction, so it does not reserve or lock the appointment in Scheduling.

**Local verification.** On Windows, the full Maven reactor passed 39 tests with zero failures, errors, or skips, including five Treatment linkage tests and nine Scheduling client cases. The frontend typecheck and both Vite builds passed. All nine legacy FastAPI tests passed against disposable SQLite in 30.73 seconds with one Starlette deprecation warning. Python and shell syntax, whitespace, and the public-release scan passed. The revised synthetic CA and all three workload leaf certificates passed Windows OpenSSL strict X.509 verification. Live Compose verification runs in Linux CI.

**Native verification.** The packaged Identity and Scheduling services passed the Windows TLS probe with strict certificate validation, including certificate-bound token issuance, protected occurrence lookup, missing-certificate denial, and immediate revocation. The probe used temporary PostgreSQL and a local discovery fixture. A separate native PostgreSQL V5 migration probe preserved a pre-existing linked signed sheet, unlinked draft, and idempotency record, and confirmed the existing unique index still rejected duplicate links. Compose validated all five overlay files on Windows.

**Live Linux verification.** At `c7ae40f`, GitHub Actions passed all 39 Maven tests, the P0 Compose demonstration, the staff REST/SQL and Chrome workflow, Orders, Medications, and Scheduling. The new integration scenario verified mismatched and missing references, all four ineligible appointment statuses, staff authorization, idempotent linked creation, duplicate rejection on create and update, and attachment to an existing draft. A linked start accepted an acknowledged prescription and rejected a previously linked appointment after an explicit Scheduling cancellation. The scenario stopped Scheduling to verify `503` with an intact draft, then verified another `503` after workload revocation. An expired workload token was rejected, and the signed historical sheet and appointment attendance were preserved. The Treatment database contained the three expected references and no cross-service foreign key. Docker Desktop startup remains unverified on this workstation. [Linux CI run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51053770138) · [Job log](https://github.com/WalidAlsafadi/dialycore/actions/runs/51053770138/job/157632230427)

## Treatment workload identity checkpoint, 22 December 2026

**Implemented.** Identity Flyway V5 creates a separate `treatment-service` workload principal and certificate registration table. The principal has no staff account, device session, or roles. Enrollment stores only the registered client's SHA-256 certificate thumbprint. Identity issues a 60-second RS256 JWT over its private TLS listener after client certificate authentication and enrollment verification. The signed token has a workload type, the exact `dialycore-scheduling-internal` audience, and the single `scheduling.lookup` scope. It is bound to the presenting certificate.

**Authorization.** Scheduling reserves the private lookup for Treatment workload tokens on its TLS listener. It checks the scope, audience, signature, exact expiry and client certificate binding, then checks credential status over authenticated HTTPS to discovered Identity before reading. Revocation blocks previously issued tokens and new issuance. A verification outage fails closed. Authorized reads record a service actor without attributing the call to a staff UUID. Public staff authentication and Scheduling APIs still use their separate staff tokens and current grants. Gateway has no routes for issuance, status, or lookup.

**Scope.** The workload Compose overlay provisions the Treatment client certificate as a read-only secret, separate from server keys and staff signing material. No Treatment route invokes it in this milestone. Staff identity, the existing Patient validation, and the fail-closed occurrence-linking guard remain in the Treatment flow. Patient-level ABAC and linked-start validation are still pending. Appointment outcomes remain Scheduling-owned.

**Local verification.** On Windows, `mvn -B -ntp -f microservices/pom.xml verify` passed 30 tests with zero failures, errors or skips. Five new tests verify exact workload claims, staff and other workload denial, invalid signature, invalid audiences and scopes, expiry, and invalid certificate binding claims. Both Vite builds and frontend typecheck passed. The nine original FastAPI tests passed on disposable SQLite in 24.09 seconds with one Starlette deprecation warning. The Python, shell syntax and public-release checks passed. Compose v2.40.3 validated all five files together.

**Live Linux verification.** At `f474c30`, GitHub Actions passed 30 Maven tests and the P0 Compose, staff REST/SQL and Chrome, Orders, Medications, and Scheduling scenarios. The Treatment container used its enrolled client certificate to obtain a token and read the scoped Scheduling reference. Missing or unregistered client certificates, ordinary staff JWTs, an invalid signature, and expired tokens were rejected. A fresh token stopped working immediately after revocation, and the revoked certificate could no longer obtain a token. The workload token could not access the public Scheduling API, and Gateway did not expose issuance or lookup. PostgreSQL recorded the authorized private read as `SERVICE` without a staff UUID. The Treatment workflow still rejected unverified links without changing appointments or drafts. Docker Desktop startup remains unverified on this workstation. [Linux CI run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51048668343) · [Job log](https://github.com/WalidAlsafadi/dialycore/actions/runs/51048668343/job/157614902004)

**Native probe.** The Windows packaged services started their HTTP and TLS listeners. The separate Python TLS probe stopped when strict certificate validation rejected the locally generated CA fixture's missing key-usage extension. The Linux Compose fixture includes CA key usage and supplies the live result above.

## Treatment → Scheduling reference checkpoint, 22 December 2026

**Implemented.** Treatment Flyway V4 adds a nullable `schedule_occurrence_id` UUID and a partial unique index on populated references. The migration retains existing rows and stores the reference only on actual treatment sheets. There is no cross-service foreign key. Existing unlinked drafts keep their prior JSON shape and behavior. A staff create or update that supplies a reference, or a start of an already-linked draft, fails closed with `503` while authenticated verification is unavailable.

**Service identity decision required.** Identity currently issues only short-lived staff access tokens with the `dialycore-staff-api` audience, a staff subject, and a live device session. Scheduling's private GET checks `scheduling.lookup` against that staff session. The previous Scheduling scenario verifies that boundary with synthetic grants. A forwarded staff token proves the caller's staff identity rather than the identity of the Treatment process. Approval is needed for a Treatment workload identity and its Scheduling-only lookup scope, including credential issuance and revocation and how to enforce the initiating staff member's patient access. No new grants, identities, or Gateway routes were added.

**Still blocked.** The discovery-backed authenticated Treatment client, patient and appointment-status matching, and linked-start revalidation remain pending. Appointment outcomes and recurring schedules remain owned by Scheduling. Whether an already ATTENDED occurrence can be linked to a new actual Treatment record still requires policy. Matching, mismatched, and ineligible appointment acceptance tests require the authenticated integration.

**Local verification.** Windows `mvn -B -ntp -f microservices/pom.xml verify` passed 25 tests with zero failures, errors or skips, including five new Treatment guard cases. Frontend typecheck and default and staff builds passed. The nine legacy FastAPI tests passed on disposable SQLite in 50.27 seconds with one Starlette deprecation warning. A native PostgreSQL 16 probe applied V4 after V1–V3 had stored a synthetic P0 plan and signed treatment sheet. Both rows kept null references and the signed record retained its original measurements and revision. Duplicate linkage returned PostgreSQL `23505`; linking a P0 planned row returned `23514`. Python syntax, `git diff --check` and the public-release scan passed. Linux Compose verification covers only the implemented guard and schema.

**Verified Linux checkpoint.** At `6186236`, GitHub Actions passed all 25 Maven tests, the P0 Compose demo, the authenticated staff REST/SQL and Chrome workflow, Orders, Medications, and Scheduling. Through Gateway, the new guard returned `503` on linked draft creation and update and preserved the unlinked draft and its appointment. In a rolled-back SQL transaction, PostgreSQL rejected a second reference to the same occurrence using the named unique index. The database inspection found no cross-service foreign key. The existing private lookup checks passed with `401` for unauthenticated requests, `403` for an ungranted staff token, and `404` through Gateway. This is evidence of the existing staff authorization boundary. A Treatment service principal was unavailable for live verification. Docker Desktop startup remains unverified on this workstation. [Linux CI run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51040254924) · [Job log](https://github.com/WalidAlsafadi/dialycore/actions/runs/51040254924/job/157586370033)

## Scheduling & Resources first checkpoint, 22 December 2026

**Implemented.** Scheduling is an opt-in Spring service discovered through Eureka, configured by Config Server, and backed by a private PostgreSQL database with its own Flyway V1. It owns rooms and aggregate machine counts, recurring versions and slots, dated occurrences, exceptions, and dated capacity overrides. Public routes go through Gateway. The service enforces current permissions, forwards the authenticated actor for Patient REST verification on new plans and bookings, and exposes a separate permission-protected occurrence reference on the private backplane. Identity Flyway V4 declares the Scheduling permissions with zero default grants.

**History and concurrency.** Booking, explicit replacement, recurrence changes and capacity overrides share one transaction-scoped PostgreSQL lock across service replicas. A booking checks the room, date and period before insertion. An override below existing reservations flags the conflict and preserves those appointments. MISSED and ATTENDED remain independent; an explicit reschedule creates a linked replacement while preserving an original MISSED result. Version changes roll back if a replacement exceeds capacity. Successful writes and minimal outbox events commit together.

**Open decisions.** Scheduling role assignments, patient-context grants, trusted Treatment identity for lookup, operational period names and timing, facility timezone, and attendance/correction policy still need approval. This increment uses explicit date materialization with no automatic horizon, future-effective recurrence replacements, and an explicit reason for cancellation or replacement. Proposed API names, recurrence and exception codes, and other initial behavior are recorded in the [Scheduling guide](../microservices/README.md#optional-scheduling-checkpoint).

**Local verification.** On Windows, `mvn -B -ntp -f microservices/pom.xml verify` passed 20 tests with zero failures, errors or skips, including five focused Scheduling tests. Frontend typecheck and both Vite builds passed. The nine original FastAPI tests passed on disposable SQLite in 44.59 seconds with one Starlette deprecation warning. Compose v2.40.3 validated all four files together. Python syntax, CI shell syntax, `git diff --check`, and the public-release scan passed. Docker Desktop startup remains unverified on this workstation.

**Native PostgreSQL 16 probes.** Disposable Windows instances applied the migration SQL and confirmed all six tables. Spring JDBC exercised the packaged service's planning lock with two concurrent requests for the last machine. The outcomes were `201` and `409`, with one appointment retained after a zero-capacity override flagged the conflict. Another probe used a synthetic eligibility fixture and verified missed-history retention, the explicit replacement link, recurrence rollback on exhausted capacity, and revision of an eligible future occurrence.

**First Linux run.** At `c3da787`, Maven, P0 Compose, staff REST/SQL and Chrome, Orders, and Medications passed. Scheduling reached the private lookup after passing the live booking, eligibility, outcome, versioning and concurrency scenarios. The demo harness stripped the newline separator when the unauthenticated private lookup returned an empty response body. The follow-up makes the status marker explicit and supplies the synthetic authorization header over standard input. [First CI run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51030543839)

**Verified Linux checkpoint.** At `8bdfd0d`, GitHub Actions passed 20 Maven tests with zero failures, errors or skips, the seven-container P0 demo, the protected staff REST/SQL demo, staff typecheck and build, Chrome through Gateway, and the Orders and Medications demos. The live `scheduling_demo.py` passed authorized Patient REST, ungranted staff denial, private occurrence lookup, simultaneous last-slot booking, capacity conflict without cancellation, independent Monday MISSED and Wednesday ATTENDED outcomes, explicit replacement and retry, historic recurring versions, and rollback on a blocked revision. PostgreSQL checks confirmed local ownership, one persisted reservation in the capacity race, a transactional outbox event for the replacement, and zero Treatment rows for the appointment scenario. [Successful Linux run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51032356817) · [Job log](https://github.com/WalidAlsafadi/dialycore/actions/runs/51032356817/job/157559357539)

**Handoff.** The occurrence lookup is ready for a later Treatment integration increment once the caller identity and access scope are approved. Staff Scheduling screens and Treatment occurrence linkage remain planned.

## Clinical Orders checkpoint, 22 December 2026

The [approved implementation contract](APPROVED_IMPLEMENTATION_CONTRACT.md) supersedes the older global acknowledgment design. First increment implemented versioned dialysis prescriptions on a dedicated PostgreSQL database. Physician issue and discontinuation require the physician role and current permission, and nurse acknowledgments are unique per staff UUID and version. Replacement issuance supersedes the previous version under the prescription lock. Clinical parameters remain intact. Draft creation uses a UUID idempotency key and successful writes append a local outbox event in the same transaction.

The opt-in Orders Compose overlay activates verified linking on Treatment start. Treatment rechecks Patient eligibility and verifies the exact version and caller's acknowledgment over direct discovery-backed REST. It saves the version UUID and settings snapshot, including the prescribed target weight when present. New Patient rows default to ACTIVE. Previously unclassified Patient rows retain their data and are blocked in this overlay until an authorized lifecycle decision assigns their status. Existing academic and staff modes remain available as separate deployments.

**Prescription verification.** The Windows Maven reactor passed 15 tests, including the new fail-closed eligibility and verified-snapshot tests. Frontend typecheck and the default Vite build passed. At `56bc566`, Linux CI passed the original P0 Compose demo, the staff REST/SQL and Chrome checks, and the prescription REST/SQL scenario against the Orders overlay. Docker Desktop remains unavailable on this workstation. [Prescription checkpoint run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51016915500)

**Medication increment.** The Orders database now has Medication → Variant → Medication Order and a separate substitution table. The API provides search, authorization-gated catalog submission and activation, physician prescriptions with mandatory active variant, historical product snapshots, independent dosage fields, new courses, early stops, and physician-authorized substitution links. Substitution records the approval without automatically changing either course. Live checking uses designated fixture grants in disposable CI data.

**Local verification on Windows.** At `a0ddc69`, `mvn -B -ntp -f microservices/pom.xml verify` passed 15 tests with zero failures or errors. Frontend typecheck, the default Vite build, Python syntax checks for both Orders demos, CI shell syntax validation, `git diff --check`, and `python -B scripts/public_release_check.py` passed. The legacy FastAPI suite against disposable SQLite passed nine tests in 34.22 seconds and emitted one Starlette deprecation warning. A disposable native PostgreSQL 16 SQL probe preserved a pre-existing Patient row and Treatment planned session, kept old Patient eligibility unset, and applied ACTIVE to a new Patient row. Linux Actions provides the full Compose evidence.

**Live verification on Linux.** At `a0ddc69`, GitHub Actions passed 15 Maven tests, the seven-container academic fallback (`demo.py`), and the authenticated staff REST/SQL demo, staff frontend typecheck and build, and Chrome workflow through Gateway. With the Orders overlay enabled, `orders_demo.py` passed the prescription history, role, idempotency, per-nurse acknowledgment, PostgreSQL ownership, and Treatment snapshot checks. `medications_demo.py` passed the default-deny and designated-actor catalog checks, separate strengths and dose, active required variant and PostgreSQL foreign key, new course, substitution, early stop, historical snapshot, and local outbox checks. [Linux checkpoint run](https://github.com/WalidAlsafadi/dialycore/actions/runs/51018272626) · [Job log](https://github.com/WalidAlsafadi/dialycore/actions/runs/51018272626/job/157511476798)

**Decisions still open.** No default role receives catalog approval or submission. Confirm the designated catalog actors and approved course-state wire codes before general rollout. Course completion and automatic lifecycle effects of a substitution require a policy decision. Treatment administration, Scheduling linkage, Vascular Access prerequisites, authorized emergency starts, patient-scope authorization beyond the synthetic unit, and central audit delivery remain open. The [demo guide](../microservices/README.md#optional-clinical-orders-checkpoint) distinguishes approved workflows from proposed route names and wire codes.

The first Scheduling checkpoint above implements occurrence ownership and lookup. Treatment linkage and access verification remain later work. Resolve the catalog designation and course policy before staff-facing Orders controls are enabled.

## Extended Phase 3 checkpoint, 21 December 2026

The current target and dependency order are in the [extended specification](PHASE3_FULL_IMPLEMENTATION_SPEC.md). The academic fallback remains the seven-container deployment in `microservices/compose.yml`. The staff stack uses the additional `compose.staff.yml` and its own Compose project and volumes.

| Priority | Status | Evidence or next implementation |
|---|---|---|
| P0 academic fallback | Passed | The first staff checkpoint reached Treatment before Treatment could discover Patient. The corrected readiness check waits for Patient discovery. The original seven-container demo passed again at `0950c22`. |
| P1 staff authentication and API authorization | Passed in Linux Compose | Identity owns its Flyway schema, staff role and permission grants, device sessions and local security audit events. The live demo verified role separation, direct-port authorization, token rotation and revocation, independent storage, and the protected Treatment-to-Patient call. |
| P1 clinical workflow | Verified subset | The opt-in React staff mode passed the Chrome workflow through Gateway for patient registration/search, treatment recording, and nurse sign-and-lock. The API and database demo verified source-local transactional audit. Physician order linkage, scheduled occurrences, amendment handling, and central audit review are still open. |
| P2 service expansion | Planned | Add controlled Patient lifecycle and the Orders/Scheduling dependencies, Laboratory, central Audit delivery and search, and read-only Reporting. |
| P3 submission evidence | Partial | The architecture, setup and video outline exist. Extend them with verified workflows and prepare course report content and presentation-machine evidence. |

Docker Desktop is unavailable on this Windows workstation. Live Compose results belong to the Linux workflow. The default frontend still uses FastAPI. Staff mode sends its migrated requests to Spring Gateway. Account administration, controlled lifecycle, central audit collection and audit permission scopes remain separate work.

The first staff checkpoint `bc96ba6` passed 11 Maven tests, the frontend checks, nine original FastAPI tests, and the release scan locally. [Linux CI](https://github.com/WalidAlsafadi/dialycore/actions/runs/50765672250) exposed the P0 discovery race before its staff check could start.

The treatment-sheet checkpoint `441984c` passed the local Maven reactor with 13 tests, frontend typecheck, and both default and staff Vite builds. A disposable native PostgreSQL 16 probe verified that Flyway V1/V2 preserved an existing P0 planned session. The [Linux run](https://github.com/WalidAlsafadi/dialycore/actions/runs/50767196090) passed P0 and the protected staff REST and database checks, including one verified signature, a rejected stale write, and treatment audit persistence. Its Chrome test reached the sheet and could not locate the Status field by accessible label. The follow-up associates the label explicitly and reruns the browser check.

The [follow-up run](https://github.com/WalidAlsafadi/dialycore/actions/runs/50768537463) again passed both Compose API demos. Chrome reached the signed sheet and exposed the same labeling issue with the populated Notes field. The next checkpoint labels the sheet controls explicitly, keeps Playwright separate from the locked frontend dependencies in CI, and requires both the nurse role and the signing permission for sign-and-lock.

The final runtime checkpoint [`0950c22`](https://github.com/WalidAlsafadi/dialycore/commit/0950c226efc7634da006b380bfd0cf448d2aa6b0) passed 13 Maven tests, frontend typecheck, both Vite builds, and the public-release scan. [Linux CI](https://github.com/WalidAlsafadi/dialycore/actions/runs/50769490876) ran both Compose stacks and passed P0, the authenticated REST and PostgreSQL checks, and the Chrome workflow against Gateway. A separate local Chrome smoke check used synthetic API stubs and did not exercise the Gateway.

The later Clinical Orders checkpoint above records prescription versioning and Treatment linkage. Scheduling occurrence references and protected central audit ingestion and search remain planned.

## Academic fallback checkpoint

**Status on 14 December 2026.** The Spring stack is implemented and verified. All seven containers built and started on Linux GitHub Actions, and the live demo passed. Windows Docker Desktop startup remains unverified on this workstation.

- **Implementation branch** `phase-3-spring-microservices`
- **Last verified application commit** [`4b6ee0c6149aa4c6635f5536619c2bd9f87d435b`](https://github.com/WalidAlsafadi/dialycore/commit/4b6ee0c6149aa4c6635f5536619c2bd9f87d435b)
- **Original application baseline** `ccc07615dcfa225a47b49e6ee9acc1f3e7243047`

## Milestone checklist

- [x] Create the dedicated branch and isolate the Spring stack in `microservices/`.
- [x] Package Config Server, Eureka, Gateway, Patient Service, and Treatment Service in one Maven reactor.
- [x] Implement Patient create, retrieve, and search with synthetic identifier, name, and birth-date validation and database uniqueness.
- [x] Implement Treatment create, retrieve, and list with separate planned and performed records and independent PostgreSQL storage.
- [x] Verify patient references over discovery-backed REST and route client operations through Gateway.
- [x] Build and start the seven-container Compose stack and complete the end-to-end demo in Linux CI.
- [x] Rerun the original FastAPI tests with disposable SQLite data and run the public-release scan.
- [x] Publish the verified application commit and provide the architecture, endpoints, Compose instructions, demo script, and video walkthrough.
- [x] Establish persistent root guidance, acceptance criteria, and this progress record.
- [ ] Run the documented startup and demo on the presentation machine with Docker Desktop if the submission needs Desktop-specific evidence.

## Verification evidence

| Acceptance | Result | Evidence |
|---|---|---|
| A1 | Passed | The final Maven reactor built all five applications. Nine Java tests passed on Linux CI with JDK 21 and locally with JDK 25 targeting Java 21. |
| A2–A5 | Passed | The live script created, retrieved, and searched a patient, rejected invalid and duplicate identifiers, created planned and performed sessions, and rejected an unknown patient UUID. The returned hospital number came from Treatment's REST lookup. SQL checks verified the stored records, separate schemas, and the absence of a Treatment foreign key to Patient. |
| A6–A8 | Passed | Config Server returned the Patient configuration, Eureka reported `GATEWAY`, `PATIENT-SERVICE`, and `TREATMENT-SERVICE` as UP, and both Gateway routes worked. The script verified that Gateway did not expose the internal patient lookup. |
| A9 | Passed on Linux CI. Docker Desktop startup pending. | GitHub Actions built, started, exercised, and stopped the dedicated stack. Compose v2.40.3 validated the configuration on Windows. A separate Windows native run used five Spring processes and two disposable PostgreSQL 16.16 instances to verify HTTP and database ownership. |
| A10 | Passed | Nine original FastAPI tests passed against disposable SQLite. The branch diff preserves the original application, deployment, and public demo files. The public-release scan passed. |
| A11–A12 | Passed | Public branch and submission guide provide the implementation, architecture and data diagrams, endpoints, PowerShell examples, and video walkthrough. |

[Successful CI run and logs](https://github.com/WalidAlsafadi/dialycore/actions/runs/49252443644) · [Submission guide and REST examples](../microservices/README.md) · [Executable demo](../microservices/scripts/demo.py)

## Checkpoints and fixes

- `c0406be` added the five Spring applications, independent databases, Compose, pipeline, tests, and demonstration guide.
- `b477072` fixed injection of the externalized Patient page size after a controller test caught a default-value issue.
- `4b6ee0c` isolated Treatment's REST transport from Eureka's registry transport after live testing exposed a registration failure. Added a regression test for a missing discovery instance and verified the fix in the full local and CI stacks.
- The guidance checkpoint captures verified history after implementation. Local rechecks passed all nine Java tests and all nine FastAPI tests. The release scan, document links, and acceptance checklist also passed. The application commit above identifies the runtime code tested in CI.

## Blockers and remaining scope

Docker Desktop's engine was unavailable on the workstation used for verification. Linux CI verified Compose startup and the full demo. A Desktop-specific recording requires a workstation with Docker Desktop and Linux containers. No implementation blocker remains for the verified academic minimum.

Patient lifecycle, clinical audit, historical reporting, and the other proposed service implementations are future scope. The Spring stack is a loopback-only synthetic demonstration. The original frontend remains connected to FastAPI.

## Resume here

1. Read [project guidance](../AGENTS.md) and [the acceptance criteria](SUBMISSION_SPEC.md). Check the current branch and latest commits before making changes.
2. On the presentation machine, run the commands below and follow the [video walkthrough](../microservices/README.md#university-video-walkthrough). Record Docker Desktop verification here if it is performed.
3. For a code or deployment change, rerun Maven and the full demo. Add the exact results and a link to the new CI run, then commit the verified checkpoint on the dedicated branch.

```powershell
mvn -B -ntp -f microservices/pom.xml verify
docker compose -f microservices/compose.yml up --build --wait --wait-timeout 240
python microservices/scripts/demo.py
docker compose -f microservices/compose.yml down
```
