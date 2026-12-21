# DialyCore extended Phase 3 implementation

The approved 21 December 2026 full specification sets the target for the 26 December academic submission. [The original submission specification](SUBMISSION_SPEC.md) records the P0 acceptance criteria. [Implementation progress](IMPLEMENTATION_PROGRESS.md) identifies the code and tests that have reached each milestone.

## Architecture and delivery boundaries

- Keep Config Server, Eureka, Gateway, and the two original business services runnable with the base Compose file and P0 demo. Keep the original React/FastAPI baseline and SQLite database separate. Use only synthetic data.
- Use Gateway for migrated browser operations. Every migrated business service validates staff identity and permission itself. Use verified identity for authorship. Retain the existing React interaction patterns and make permission, loading, and partial-save states visible.
- Each persistent service owns its PostgreSQL database, user, schema, and migrations. Use UUIDs and typed discovery-backed REST. Set timeouts and propagate request correlation. Keep clinical records, attribution, and source snapshots over time. Report composition reads authorized source APIs and may remain stateless.
- Store audit events with clinical writes in the same local transaction. A separate delivery path retries with bounded backoff and idempotent central append. Capture sensitive reads and export events explicitly. Preserve role-specific audit scopes and verify what is actually collected.
- Align future interoperability with FHIR R4. Candidate mappings include Patient, Encounter and Procedure, MedicationRequest and MedicationAdministration, ServiceRequest and Observation, and AuditEvent.

## Eight service boundaries

| Owner | Target data and workflows |
|---|---|
| Identity & Access | Staff identity and profile, account state, multiple roles, permissions and overrides, contextual access, short-lived signed JWTs, rotated refresh tokens and device revocation. Verify current permissions for high-risk writes and record security events. Administration grants no implicit clinical authority. |
| Patient Management | UUID, unique hospital and required government identifiers, demographics and optional emergency contact. Controlled states are `ACTIVE`, `TEMPORARILY_INACTIVE`, `TRANSFERRED`, `DIALYSIS_DISCONTINUED`, and `DECEASED`. Preserve actor and append-only history. Discontinuation reasons cover transplant, recovery, another modality, and clinically justified other. Physician reactivation requires justification and a new active schedule. Death reversal requires audited correction. Preserve medical conditions, allergy knowledge, surgeries, and controlled merges. Restrict internal identity and lifecycle lookup. |
| Dialysis Treatment | Preserve the original clinical sheet and its measured values. Use `DRAFT`, `IN_PROGRESS`, `COMPLETED`, and `TERMINATED_EARLY` with one authenticated nurse sign-and-lock action. Retain authorized amendments, prescription-version and dry-weight snapshots, deviations and access used. Record actual medications, complications, interventions, vascular-access history, and transfusions with optional session links. Link actual treatments to scheduling outcomes without rewriting recurrence. |
| Clinical Orders & Medications | Versioned dialysis prescriptions and dry weight with `DRAFT`, `ISSUED`, and `ACKNOWLEDGED`, physician issue and nurse acknowledgment. Preserve superseded versions and treatment deviations. Own patient prescriptions, hospital medication catalog, substitutions, and ordered anticoagulation. Keep historical prescriptions through renewal and discontinuation. |
| Scheduling & Resources | Recurring versions and dated occurrences with effective dates, weekday, period, room, and duration. Capacity is the number of machines in each room. Preserve attended, missed, cancelled, rescheduled, closure, and off-schedule history. |
| Laboratory & Diagnostics | Authorized manual generic, serology, and culture results with dates, specimen, provenance, unknown status, and correction history. Map legacy Analysis when meaning is known and retain ambiguous mappings for review. |
| Reporting & Analytics | Read-only composition for individual historical and monthly unit reports. Use authorized sources, pagination, clear time ranges, denominators and missing data. Include verified adequacy inputs only. Support browser Print / Save as PDF and audit generation or export. |
| Clinical Audit & Governance | Append-only central event storage with actor, action, entity, dates, outcome, reason, correlation, and redacted metadata. Separate clinical and security scopes. Protect search and export and audit their use. Ingest by unique event ID and restrict storage mutation. |

## Dependency order

| Priority | Implementation and exit evidence |
|---|---|
| P0 | Keep the original two-service stack, separate databases, interservice REST, Gateway, Config Server, and Eureka reproducible. Run the original Compose demo and legacy regression suite. Record Linux CI and Docker Desktop separately. |
| P1 | Start with Identity, enforce current staff authorization through Gateway and the Patient and Treatment services, and retain the fallback in its own Compose project. Add the React Gateway workflow for staff login, registration/search, treatment sheet and sign-lock, then protect audit access. Connect a meaningful Orders and Scheduling interaction. Verify denied access, immutable signed records and traceability end to end. |
| P2 | Expand Orders, Scheduling, Laboratory, Audit and Reporting with real ownership and workflows. Implement patient lifecycle and retain history. Add central audit delivery and replay evidence. Extend the React screens after their sources and access controls are verified. |
| P3 | Verify print-ready reports, synthetic fixtures and errors. Complete the architecture, ownership and authorization diagrams, audit strategy, setup, course PDF report content, and approximately 20-minute video outline. Verify Maven, frontend typecheck/build, Compose, the original FastAPI tests, and the release scan. |

## Confirmed decisions and implementation choices

The approved specification supplies the service boundaries, lifecycle labels and clinical roles, room capacity semantics, documented treatment workflow, read-only reporting, browser print, and audit constraints. For the initial synthetic staff slice, roles and permission grants are seeded from a migration. Separate locally supplied signing keys and demo credentials configure the opt-in Compose deployment. Its three seed accounts demonstrate a nurse, physician, and system administrator. The system administrator receives only an Identity management permission.

Use the current application as the source of clinical field names and presentation. The project defers MFA and SSO, individual machine tracking, dialyzer reprocessing, automatic lab interpretation and reference ranges, uploads, dedicated PDF generation, CSV/Excel and scheduled distribution, advanced audit anchoring, and a full FHIR API. Automated prescriptions, diagnosis, and treatment recommendations are outside scope.

The public branch, runnable academic demo, expanded implementation evidence, diagrammed architecture and data ownership, PDF report content, and video outline support the submission. Record completion of the actual presentation-machine run and video independently.
