# DialyCore academic submission specification

## Objective and boundaries

Deliver a reproducible Spring Boot microservices implementation for the MSc Advanced Software Engineering submission in the public [DialyCore repository](https://github.com/WalidAlsafadi/dialycore). Patient Management and Dialysis Treatment are the two business services in this milestone.

Use the dedicated `phase-3-spring-microservices` branch. Isolate the Spring stack in `microservices/` with its own Docker Compose configuration. The existing React/TypeScript frontend, FastAPI backend, synthetic-data generator, SQLite database, Compose stack, and public demo remain the separate submission baseline at `ccc07615dcfa225a47b49e6ee9acc1f3e7243047`. SQLite migration is outside scope. Report frontend integration only when it has been implemented and verified.

## Required infrastructure

- Use compatible stable Spring Boot and Spring Cloud releases. The implementation uses Java 21, Spring Boot 4.0.10, and Spring Cloud 2025.1.5.
- Run Spring Cloud Config Server, Eureka Discovery Server, Spring Cloud Gateway, Patient Service, Treatment Service, and two independent PostgreSQL instances.
- Externalize client configuration through Config Server. Register the Gateway and business services with Eureka. Route all client-facing business operations through Gateway. Keep the internal patient lookup within the stack.
- Make the stack reproducible in Docker Desktop with Linux containers and Docker Compose v2. Use Docker network addresses, health checks, and readiness dependencies. Each business service owns its database and controls its schema and credentials.

## Patient Management

- Store an internal UUID, first, middle, and last names, date of birth, gender, hospital patient number, government ID, optional blood group, and created and updated timestamps.
- Create patients, retrieve by UUID, and list or search patients. Validate hospital patient number, government ID, birth date, and required names in the default synthetic demo. Enforce uniqueness of the hospital patient number and government ID at the database boundary and surface conflicts through HTTP.
- Enforce approved controlled statuses and transitions wherever status is implemented. This milestone omits the status field. The broader product has five agreed statuses, including `Dialysis Discontinued`, with controlled reasons, retained patient history, and status history. Use the approved values without inventing missing labels or reasons.
- Retain clinical records and prohibit hard deletion. Document emergency contacts, structured general medical history, patient status history, and patient merging as broader design scope.

## Dialysis Treatment

- Create dialysis sessions, retrieve sessions by UUID, and list sessions belonging to a patient.
- Store sessions in Treatment's PostgreSQL database. Reference the patient using an internal UUID without a cross-database foreign key. Resolve Patient Service through Eureka, retrieve a minimal patient reference by REST, and validate that reference before persisting the session.
- Return appropriate HTTP validation and lookup errors. Preserve separate planned and performed session data. Retain treatment records and prohibit hard deletion and client-supplied staff names as clinical attribution.

## Privacy and broader design

Use synthetic data throughout. Keep unauthenticated development endpoints local to the host or protect them with appropriately scoped authentication and authorization. Preserve privacy in fixtures, logs, database exports, screenshots, and published code. Present the stack as a local academic demonstration and avoid production security or clinical compliance claims.

| Proposed business service | Submission scope |
|---|---|
| Identity | Planned. Staff identity, authentication, authorization, and stable clinical actor references. |
| Patient Management | Implemented minimum. Registry and patient identity. The full design adds controlled lifecycle, retention after discontinuation, and the broader Patient features above. |
| Dialysis Treatment | Implemented minimum. Session recording and patient verification. The broader design records actual operational exceptions in performed treatment records while preserving recurring plans. |
| Orders and Medication | Planned. Clinical orders, medication prescriptions, and their relationship to actual administrations. |
| Scheduling and Resources | Planned. Recurring schedules and room capacity expressed as the number of available dialysis machines. Individual machine tracking is outside scope. |
| Laboratory and Diagnostics | Planned. Laboratories, cultures, serology, and diagnostic records. |
| Reporting and Analytics | Planned for Spring. Historical patient reports remain in broader scope. Role-specific dashboards are deferred. |
| Clinical Audit | Planned. Traceable append-only records and the approved audit access model. Preserve existing approved privileges without inferring new audit grants. |

REST is the integration required for this milestone. Event-based integration with the Outbox pattern and HL7 FHIR compatibility are broader architecture considerations. Shared audit, patient lifecycle, and historical reporting work must avoid the limitations identified in the original app, including destructive deletion, free-text statuses, weak attribution, and incomplete history. These areas should not delay delivery of the academic minimum.

## Acceptance criteria

| ID | Required evidence |
|---|---|
| A1 | Maven builds and packages all five Spring applications. Automated tests run successfully and results identify the tested commit and environment. |
| A2 | Through Gateway, create and retrieve a patient, list or search patients, reject invalid input, and reject duplicate identifiers. |
| A3 | Through Gateway, create and retrieve a dialysis session and list a patient's sessions. Show distinct planned and performed records and validation of their timing. |
| A4 | Show that each PostgreSQL instance contains only its owning service's tables and records. Show the patient UUID in the Treatment row and verify the absence of a cross-database foreign key. |
| A5 | Show Treatment obtaining a patient reference from Patient Service via discovery-backed REST. Demonstrate an unknown patient rejection before storage. |
| A6 | Show Gateway, Patient Service, and Treatment Service registered and healthy in Eureka. |
| A7 | Show Config Server returning the externalized service configuration and clients using it. |
| A8 | Show Gateway routing to both services. Keep the internal lookup and database ports outside the client-facing API. |
| A9 | Build and start the seven-container stack with the dedicated Compose file. Run the live demo. Record whether each result came from Docker Desktop or Linux CI and identify any environment-specific step still unverified. |
| A10 | Compare the branch with the original baseline and rerun the original nine FastAPI tests against disposable SQLite data. |
| A11 | Publish the code on the dedicated GitHub branch. Provide the branch, commit, implemented components, verification results, Docker commands, REST commands, and remaining limitations. |
| A12 | Provide a guide with the eight-service architecture, implemented and planned components, infrastructure, both database designs, a REST sequence diagram, endpoints with sample requests, Compose startup, and steps for the university demonstration video. Provide a runnable synthetic demo script. |

The demo script must show Config Server, Eureka, service registration, Gateway routing, creation and retrieval of a patient and a dialysis session, the Treatment-to-Patient REST lookup, and evidence from both PostgreSQL databases. The [Phase 3 guide](../microservices/README.md) contains the startup commands, REST examples, and video walkthrough. The [progress log](IMPLEMENTATION_PROGRESS.md) records actual results and outstanding evidence.

## Delivery order

1. Establish architecture guidance and compatible infrastructure.
2. Implement both business services, dedicated PostgreSQL persistence, and REST operations.
3. Integrate the discovery-backed REST call, Gateway, and Compose.
4. Compile, test, diagnose failures, and fix them. Record verified evidence at each meaningful checkpoint and commit it on the dedicated branch.
5. Complete the submission guide and runnable demonstration. Preserve enough evidence and next steps for a new session to resume from the latest commits.
