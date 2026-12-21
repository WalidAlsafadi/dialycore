# DialyCore — Approved Design & Codex Implementation Contract

> **Status:** user-approved design baseline, 21 December 2026.
> **Scope:** Spring Boot microservices branch `phase-3-spring-microservices`.
> **Purpose:** enforce the decisions made during detailed architecture, ERD, API and workflow review. This describes the **TARGET DESIGN**, not a claim that every item is implemented.
> **Owner:** the project owner. Codex must not silently change agreed clinical/business rules.

## 0. Mandatory Codex operating rules

1. Read this entire document **before work**, together with `AGENTS.md`, `docs/SUBMISSION_SPEC.md`, `docs/PHASE3_FULL_IMPLEMENTATION_SPEC.md`, `docs/IMPLEMENTATION_PROGRESS.md`, existing source, migrations, tests, and Compose files. Check the actual branch HEAD. Older documents may reflect superseded design.
2. Precedence: **(A)** professor's original assignment for submission minimum; **(B)** this document for *approved intended design*; **(C)** inspected source + passing tests for *existing implemented behavior*; **(D)** older proposals/specs for historical context. On contradictions, do not implement obsolete requirements. Preserve the verified academic fallback and plan a compatible migration.
3. **Never invent and silently approve** clinical workflows, states, values, medications, clinical thresholds, permissions, domain relationships, hospital policies, API paths, user roles or new services. Routine implementation choices (SQL constraints, migration naming, transactional plumbing, DTO naming) can be made if consistent. Mark unapproved choices as `PROPOSED` and escalate high-risk or clinical ambiguities to owner.
4. Work **one small verifiable milestone at a time**; inspect → edit → unit/integration tests → Compose demos when relevant → record factual results → commit. Preserve existing P0 API and original FastAPI/React baseline; do not introduce destructive DB migrations or delete volumes.
5. **Do not rewrite this contract** as part of implementation, without explicit approval. Document newly discovered conflicts and remaining decisions; do not interpret “finish all services” as permission to invent medical features.
6. Use **synthetic data only**. No real patient data, private keys, secrets, demo passwords, real personal IDs in public repo, tests, screenshots or video. This is a local academic demo, not validated clinical software.
7. Track separately: **APPROVED DESIGN / IMPLEMENTED / TESTED / DEFERRED**. A UML diagram, stub, seeded permission, local outbox, or mock is **not** proof of a working end-to-end feature.
8. Protect submission deadline: verified Patient + Treatment + Gateway + Eureka + Config + Docker evidence, PDF and mandatory video take precedence over speculative breadth.

### Absolute architectural invariants

- **Eight business services**: Identity & Access; Patient Management; Dialysis Treatment; Clinical Orders & Medications; Scheduling & Resources; Laboratory & Diagnostics; Reporting & Analytics; Clinical Audit & Governance. Infrastructure: Gateway, Eureka, Config Server.
- **Seven persistent independently owned service databases**; Reporting initially has **no canonical database**. Physical FK **within** a service's database; **no cross-service physical FK**, direct reads of another service's DB, shared clinical write tables, or shared application DB credentials.
- Cross-service references = stable **UUIDs** verified via authenticated internal REST/events; source records aren't hard-deleted. Authenticated actor IDs come from token/session context, **never arbitrary client-supplied actor names/IDs**.
- **Planning belongs to Scheduling. Actual dialysis belongs to Treatment. Prescribing belongs to Orders. Administered medication belongs to Treatment.**
- Catalog structure **`MEDICATION → MEDICATION_VARIANT → MEDICATION_ORDER`**, with required order-to-variant FK; catalog product strength is not the patient's prescribed dose.
- Dialysis prescription global lifecycle **`DRAFT → ISSUED → SUPERSEDED or DISCONTINUED`**. **No global ACKNOWLEDGED state**. Individual nurse acknowledgments stored separately.
- Actual session lifecycle **`DRAFT → IN_PROGRESS → COMPLETED or TERMINATED_EARLY`**. Signed/locked is a condition derived from unique signature, not a fifth status. Signed originals immutable; separately authorized amendments.
- Patient status values **`ACTIVE`, `TEMPORARILY_INACTIVE`, `TRANSFERRED`, `DIALYSIS_DISCONTINUED`, `DECEASED`**.
- Missed Monday stays **MISSED** if patient simply attends regularly scheduled Wednesday (**ATTENDED**). No automatic replacement.
- Critical writes and local `OUTBOX_EVENT` commit **atomically**; events reach central Audit by authenticated retriable internal REST with idempotent `event_id`. Central auditing is not same as source-local logging.
- System administrator gains **no implicit clinical privileges**. Each service enforces authorization, not Gateway alone.

## 1. Academic deliverables and implementation boundaries

**Project:** DialyCore, hemodialysis unit records and treatment management.
**Course:** Advanced Software Engineering ICTS 6302, MSc IT, Islamic University of Gaza; Dr. Abdelkareem Alashqar.
**Target deadline:** 26 December 2026.

**Professor's minimum (from original Running Project assignment):**
- ONE PDF: page 1 required cover (course name+ID, project title, student name+ID, instructor, month/year); page 2 public GitHub repo link and public Google Drive/YouTube video link; remaining pages project documentation. No explicit PDF page limit. **Do not invent student ID or video link.**
- Revise Phase 1 Features List; describe microservices design with API Gateway, Registry/Discovery, Config Server; data ownership/shared data; select **at least two data-owning services** and detail their **REST Create and Read**; show detailed interservice REST retrieval.
- Implement selected services with Spring Boot, Gateway, Registry, Config; deploy in **Docker Desktop**; publish GitHub.
- Mandatory ~20-minute video **2 min intro + 7 min documentation + 6 min Spring implementation + 5 min Docker Desktop**. Older allocations elsewhere are superseded.

**Selected minimum services:** **Patient Management + Dialysis Treatment**. Existing academic P0 stack implements both, PostgreSQL ownership, Gateway/Config/Eureka and Treatment→Patient discovery-backed REST; preserve it. Expanded staff stack implemented **a subset** of Identity, protected APIs and nurse sign-and-lock in Linux CI as of 21 Dec 2026. **Docker Desktop workstation run, full Orders/Scheduling/Lab/Reporting/Central Audit, final PDF/video remain to be checked separately**. Inspect `docs/IMPLEMENTATION_PROGRESS.md` and latest CI for current evidence; do not assume this snapshot remains current.

## 2. Infrastructure, integration and deployment

- React/TypeScript web frontend; keep original FastAPI/SQLite baseline working. Staff-mode frontend routes migrated requests through Spring Gateway. Avoid claiming all UI screens migrated.
- Spring Boot business services, Spring Cloud Gateway, Eureka Registry and Config Server. Gateway is client-facing ingress; Eureka locates instances but does not proxy requests; Config Server serves centralized externalized configuration.
- Backend-to-backend internal REST directly to discovered destination, **not through external Gateway**. Use load-balanced client, trusted authorization, correlation ID, appropriate timeouts/errors. Do not query foreign DB.
- Each persistent service independently migrates/owns its PostgreSQL schema, credentials and data. Seven physical DB servers aren't necessary: logical separation and least-privilege DB access are essential.
- P0 Compose remains separately bootable and tested; opt-in staff Compose uses distinct project/volumes. Health checks/readiness, private DB ports, host-loopback demo only. Docker Desktop verification must be reported separately from Linux CI.
- JWT access tokens signed/short-lived, refresh rotation, per-device revocation; current account/permissions checked on critical writes. Each business service verifies permission and contextual access.
- Internal REST handles unavailable dependencies (timeouts, `503`) without inventing records or bypassing validation. Retries only for safe/idempotent operations.
- HL7 FHIR **R4 alignment** is a design goal (Patient; Encounter/Procedure; MedicationRequest/Administration; ServiceRequest/Observation; AuditEvent); do not falsely claim full compatibility or certification.

### Data-reference rules

- Service-local FKs: e.g. `MEDICATION_VARIANT.medication_id` references `MEDICATION`; `SESSION_SIGNATURE.session_id` references `DIALYSIS_SESSION`.
- Cross-service IDs (no FK): `DIALYSIS_SESSION.patient_id`, `DIALYSIS_SESSION.prescription_version_id`, `DIALYSIS_SESSION.schedule_occurrence_id`, all staff actor UUIDs, `CULTURE.session_id`. Only verified authenticated internal APIs can validate source.
- A successful REST lookup is **not** a cross-service database transaction. Recheck critical prerequisites on critical state change.
- Historical *snapshot* fields (drug names, dry weight, access site, signed prescription details) record what was applicable then; never silently rewrite history when canonical values change.
- UTC timestamps for events; explicit unit/precision for measurements; no guessed medical reference limits.
- Creation timestamps on data tables; appropriate updated timestamps/actor attribution on mutable entities; immutable version/history rows cannot be silently updated.

## 3. Identity & Access — database and rules

**Tables:**
- `USERS`: `user_id UUID PK`, `username UNIQUE REQUIRED`, `email UNIQUE NULL`, `password_hash`, `is_active`, `last_login_at`, `created_at`, `updated_at`.
- `STAFF_PROFILES`: `staff_id UUID PK`, `user_id FK UNIQUE REQUIRED`, `first_name`, `last_name`, `job_title`, `department`, `phone_number NULL`, `professional_license NULL`, timestamps. Exactly one profile for each staff account; no mandatory license for nonclinical admin.
- `ROLES`: `role_id PK`, `role_code UNIQUE`, `role_name`, `description`, `is_active`, timestamps.
- `PERMISSIONS`: `permission_id PK`, `permission_code UNIQUE`, `description`, `created_at`.
- `USER_ROLES`: `user_role_id PK`, `user_id FK`, `role_id FK`, `assigned_at`, `assigned_by_user_id`. Unique (user_id, role_id). Multiple roles per user.
- `ROLE_PERMISSIONS`: `role_permission_id PK`, `role_id FK`, `permission_id FK`, `created_at`. Unique (role_id, permission_id).
- `USER_PERMISSION_OVERRIDES`: `override_id PK`, `user_id FK`, `permission_id FK`, `effect ALLOW|DENY`, `reason`, `granted_by_user_id FK`, `expires_at NULL`, `created_at`. Explicit DENY wins; contextual ABAC still applies. Grants require authorization and audit.
- `AUTH_SESSIONS`: `session_id PK`, `user_id FK`, hashed refresh token material, `device_info`, `created_at`, `expires_at`, `last_used_at`, `revoked_at NULL`. A separate token history table is a permissible security engineering choice if rotation demands; raw refresh tokens must never be stored.

**Behavior:** default-deny authorization; multi-role hybrid RBAC + per-user controlled overrides + contextual ABAC (e.g. authorized clinical scope/patient). System admin does not inherit patient, medication, treatment, signing or audit privileges. Role and grant changes audited. Token revocation/current permission checks for critical operations; avoid hard-deleting staff IDs used in clinical history. Hospital policy configurable in principle; **full multi-hospital tenancy is not approved**. MFA/SSO deferred.

**Verified staff demo permission boundaries:** nurse can read/register patient and create/edit/sign own authorized treatment; physician can read Patient/Treatment, not sign in demo; system admin has Identity management not clinical access. Do not extrapolate these seeds into every hospital role.

## 4. Patient Management — database and rules

**Tables:**
- `PATIENT`: `patient_id UUID PK`, `hospital_patient_number UNIQUE REQUIRED`, `government_id UNIQUE REQUIRED`, `first_name REQUIRED`, `middle_name NULL`, `last_name REQUIRED`, `date_of_birth REQUIRED`, `gender`, `blood_group NULL`, `status`, `allergy_status`, `created_at`, `created_by_user_id`, `updated_at`, `updated_by_user_id`.
- `PATIENT_STATUS_HISTORY`: `id PK`, `patient_id FK`, `previous_status`, `new_status`, `reason`, `discontinuation_reason NULL`, `changed_by_user_id`, `changed_at`; append-only.
- `MEDICAL_CONDITION`: `id PK`, `patient_id FK`, `condition_name`, `diagnosis_date NULL`, `status`, `notes NULL`, actor/timestamps.
- `ALLERGY`: `id PK`, `patient_id FK`, `substance`, `reaction`, `severity`, `notes NULL`, actor/timestamps.
- `SURGERY_HISTORY`: `id PK`, `patient_id FK`, `procedure_name`, `procedure_date`, `hospital NULL`, `notes NULL`, actor/timestamps.
- `EMERGENCY_CONTACT`: `id PK`, `patient_id FK`, `contact_name`, `relationship`, `phone_number`, actor/timestamps. 0..1 contact per patient for initial model.

**Rules:** new patient starts ACTIVE. Status enum **ACTIVE / TEMPORARILY_INACTIVE / TRANSFERRED / DIALYSIS_DISCONTINUED / DECEASED**; changes require authorized actor, reason, append-only history. Discontinuation reason includes transplant, recovery, another modality, clinically justified other. Reactivation needs physician review/justification and active scheduling; reversal of death only via audited correction. `allergy_status` distinguishes **UNKNOWN** from **NO_KNOWN_ALLERGIES** (neither should be inferred from absent rows). Search by name, hospital number, government ID under role constraints; no hard delete. Retain medical/surgery/allergy history. Patient merge **deferred**, since it affects cross-service identity. Registration **does not automatically create** schedule, prescription or session.

**Internal** `GET /internal/patients/{id}` returns only minimal reference (UUID, hospital number, eligibility/status) for trusted callers; not exposed via Gateway. Treatment must validate ACTIVE on draft creation and recheck before IN_PROGRESS. Existing history stays readable after inactivation.

## 5. Dialysis Treatment — database and workflow

**Tables:**
- `DIALYSIS_SESSION`: `session_id PK`, `patient_id UUID` external, `schedule_occurrence_id UUID NULL` external, `prescription_version_id UUID NULL` external (optional in DRAFT), `vascular_access_id UUID FK NULL`, `session_date`, `status`, `started_at`, `ended_at`, `weight_before_kg`, `weight_after_kg`, `target_weight_kg` (snapshot), `bp_before_sys`, `bp_before_dia`, `bp_after_sys`, `bp_after_dia`, `blood_flow_ml_min`, `ufr`, `ven_pressure`, `tmp`, `access_site_snapshot`, `needle_size`, `notes`, creation/update actor and timestamps. Preserve all existing UI treatment-sheet fields with clinically safe mapping; do not delete/misrepresent legacy data.
- `VASCULAR_ACCESS`: `access_id PK`, `patient_id UUID` external, `access_type`, `site`, `side`, `is_primary`, `established_date`, `ended_date NULL`, `approved_by_user_id`, actor/timestamps. Multiple historical access records, at most one current primary per patient (partial unique index).
- `SESSION_SIGNATURE`: `signature_id PK`, `session_id FK UNIQUE`, `nurse_user_id UUID` external, `signed_at`. One nurse sign/lock, no mandatory physician co-sign.
- `MEDICATION_ADMINISTRATION`: `administration_id PK`, `session_id FK`, `medication_order_id UUID NULL` external, `drug_name_snapshot`, `dose`, `route`, `administered_at`, `administered_by_user_id`, `emergency_justification NULL`, `created_at`. Unprescribed emergencies require authorized and documented exception; prescribed vs administered records remain separate.
- `SESSION_COMPLICATION`: `complication_id PK`, `session_id FK`, `complication_type`, `severity`, `outcome`, `occurred_at`, `recorded_by_user_id`, `created_at`.
- `SESSION_INTERVENTION`: `intervention_id PK`, `session_id FK`, `complication_id FK NULL`, `intervention_type`, `description`, `patient_response`, `performed_at`, `performed_by_user_id`, `created_at`.
- `PRESCRIPTION_DEVIATION`: `deviation_id PK`, `session_id FK`, `parameter`, `prescribed_value`, `actual_value`, `reason`, `authorized_by_user_id`, `authorized_at`, `created_at`. One-session physician-authorized exceptions; permanent order changes belong to Orders.
- `SESSION_AMENDMENT`: `amendment_id PK`, `session_id FK`, `field_name`, `previous_value`, `corrected_value`, `reason`, `amended_by_user_id`, `amended_at`; append-only corrected view, preserve signed original.
- `BLOOD_TRANSFUSION`: `transfusion_id PK`, `patient_id UUID` external, `session_id FK NULL`, `blood_product`, `blood_group`, `volume_ml`, `administered_at`, `recorded_by_user_id`, `created_at`; transfusion may occur without a session.
- Local service `OUTBOX_EVENT` for transactional audit.

**State:** DRAFT → IN_PROGRESS → COMPLETED or TERMINATED_EARLY. **SIGNED_LOCKED is a derived signature condition, NOT a status enum value.**

**Creation:** verified ACTIVE patient needed to create a DRAFT. A draft may lack a prescription while being prepared; if unscheduled, record authorized exception/reason. The full plan/recurrence belongs to Scheduling; Treatment never creates fictitious planned treatment for absence.

**Start:** recheck patient ACTIVE, verify applicable physician **ISSUED** prescription (or justified physician-authorized emergency exception), verify **the starting nurse** individually acknowledged exact version, plus authorization and required clinical prerequisites. Record prescription version and relevant snapshots. Validate actual access used.

**Completion/signing:** authorized nurse + signing permission; session must already be COMPLETED or TERMINATED_EARLY; validate required measurements/notes, unsigned status and latest optimistic revision. One `SESSION_SIGNATURE` and local outbox commit atomically. Stale or locked write returns `409`. For early termination, require reason; each unmeasured required value can be **NOT_OBTAINED** only with explicit reason. No fabricated measurements. Signed originals cannot be overwritten; corrections use `SESSION_AMENDMENT` plus audit.

**P0 compatibility:** original Spring fallback supports `/api/dialysis-sessions` `PLANNED/ PERFORMED` and legacy schema. Preserve it and its tests while safely migrating the full design to actual sheets + Scheduling. Do not claim fallback `PLANNED` is final appointment owner.

## 6. Clinical Orders & Medications — exact revised design

**Tables:**
- `DIALYSIS_PRESCRIPTION`: `prescription_id PK`, `patient_id UUID` external, `created_by_user_id`, `created_at`, `updated_at`.
- `PRESCRIPTION_VERSION`: `version_id PK`, `prescription_id FK`, `version_number` unique per prescription, `status`, `dry_weight_kg`, `ordered_duration_hours`, `frequency_per_week`, `blood_flow_ml_min`, `dialysate_flow_ml_min`, `dialyzer_type`, `anticoagulation_plan`, `notes`, `issued_by_user_id`, `issued_at NULL`, `created_at`. Issued historic versions immutable, each material change creates a new version.
- `PRESCRIPTION_ACKNOWLEDGMENT`: `acknowledgment_id PK`, `version_id FK`, `nurse_user_id UUID` external, `acknowledged_at`, `created_at`; unique (`version_id`, `nurse_user_id`). Nurses personally acknowledge applicable version. New version requires new nurse acknowledgment.
- `MEDICATION`: `medication_id UUID PK`, `generic_name`, `description`, `is_active`, `created_at`.
- `MEDICATION_VARIANT`: `variant_id UUID PK`, `medication_id FK NOT NULL`, `brand_name NULL`, `strength_value`, `strength_unit`, `dosage_form`, `is_active`, `created_at`. Separate variant for each strength and formulation under same medication; support concentrations where needed.
- `MEDICATION_ORDER`: `order_id PK`, `patient_id UUID` external, **`variant_id FK NOT NULL`**, `drug_name_snapshot NOT NULL` and variant strength/form snapshot, `prescribed_dose`, `dose_unit`, `units_per_dose` if meaningful, `administration_route`, `frequency`, `number_of_doses NULL`, `quantity NULL`, `date_prescribed`, `duration_days NULL`, `course_status`, `discontinuation_reason NULL`, `notes`, `prescribed_by_user_id`, `created_at`, `updated_at`.
- `MEDICATION_SUBSTITUTION`: `substitution_id PK`, `original_order_id FK`, `replacement_order_id FK`, `reason`, `authorized_by_user_id`, `authorized_at`, `created_at`. Physician authorization, preserve original.

**Correct global prescription state (supersedes older `ACKNOWLEDGED`):** `DRAFT` → `ISSUED` → `SUPERSEDED` (when replacement issued), or `DISCONTINUED` (physician discontinues). Nurse acknowledgment does **not** change `PRESCRIPTION_VERSION.status`. A physician-authorized new version supersedes the old and retains historical prescribed dry weight/treatment parameters.

**Medication catalog decision — STRICT:**
1. Clinician searches by name/formulation/strength; frontend never asks them to type a UUID. Backend manages IDs.
2. Zinc 20 mg tablet vs Zinc 25 mg tablet are **two variants** of general Zinc medication; medication strength belongs to Variant. “Prescribe 40 mg” is an **order dose**, conceptually separate from 20 mg tablet strength. Do not auto-prescribe or automatically equate doses; calculations need unit compatibility and clinician verification.
3. If an existing medication lacks a strength, authorized clinician selects **Add New Variant**. If drug identity isn't listed, **Add New Medication**. Backend duplicate checks, structured mandatory fields, controlled approval; hospital policy can require designated clinician/pharmacist authorization. Pending catalog entries cannot bypass policy.
4. A saved medication order always references a **valid catalog variant** (`variant_id` NOT NULL). **Do not use nullable `medication_id`, free-text-only medication orders, or deferred FK backfilling.** Create/approve catalog record first, then prescribe, under appropriate exception workflow.
5. Preserve drug name + variant/strength snapshots to keep historic prescriptions readable after catalog reclassification/deactivation. Do not physically delete catalog variants referenced by orders.
6. Each new course creates a new Medication Order; early stop recorded with reason. Authorized substitution links old and new and retains both. Orders ≠ administrations.

**Clinical order workflow:** authorized physician drafts → issues/locks version → each responsible nurse reviews and acknowledges that specific version → Treatment verifies version and nurse acknowledgment before start.

## 7. Scheduling & Resources

**Tables:**
- `ROOM`: `room_id PK`, `room_name UNIQUE`, `machine_capacity`, `is_active`, actor/timestamps. **No individual machine inventory**.
- `RECURRING_SCHEDULE`: `schedule_id PK`, `patient_id UUID` external, `version`, `effective_from`, `effective_until NULL`, `status`, `created_by_user_id`, timestamps. One current schedule per patient; retain prior versions.
- `SCHEDULE_SLOT`: `slot_id PK`, `schedule_id FK`, `room_id FK`, `day_of_week`, `period`, `planned_duration_hours`, `created_at`; recurring version can have many weekdays.
- `SCHEDULE_OCCURRENCE`: `occurrence_id PK`, `slot_id FK NULL` for ad hoc occurrences, `patient_id UUID` external, `room_id FK`, `appointment_date`, `period`, `status`, timestamps. **REMOVE `treatment_session_id`** from old proposed Scheduling ERD; Treatment owns `schedule_occurrence_id` on actual sessions.
- `SCHEDULE_EXCEPTION`: `exception_id PK`, `occurrence_id FK`, `replacement_occurrence_id FK NULL`, `exception_type`, `reason`, `recorded_by_user_id`, `recorded_at`.
- `ROOM_CAPACITY_OVERRIDE`: `override_id PK`, `room_id FK`, `effective_date`, `period`, `available_machines`, `reason`, `created_by_user_id`, `created_at`. If override drops capacity below existing bookings, flag conflict, **do not silently cancel appointments**.

**Appointment statuses:** `SCHEDULED`, `ATTENDED`, `MISSED`, `CANCELLED`, `RESCHEDULED`. Appointment **ATTENDED** is not the same as Treatment **COMPLETED**. Mark missed without creating fake treatments.

**Approved missed example:** Monday MISSED; patient attends normal Wednesday appointment → Wednesday ATTENDED; Monday remains MISSED; **no automatic makeup, replacement link, or alteration of recurring schedule**. Only explicit rescheduling/extra Tuesday appointment creates a new occurrence linked to original missed via `SCHEDULE_EXCEPTION`.

**Capacity:** available machines per room + date + period; booking count enforced atomically in transaction (handle concurrent last-slot requests), not UI-only. No machine IDs. A new recurring version updates eligible future unfinalized occurrences, preserves past outcomes. Room closures/off-day changes and exceptions captured explicitly.

Scheduling validates patient eligibility through Patient REST. Actual treatment owns occurrence UUID; confirmation of attendance through authorized API/event, not direct DB queries.

## 8. Laboratory & Diagnostics

**Tables:**
- `LAB_INVESTIGATION`: `investigation_id PK`, `patient_id UUID` external, `test_code`, `test_name`, `specimen`, `collected_at`, `laboratory_name`, `created_by_user_id`, `created_at`.
- `LAB_RESULT_VERSION`: `version_id PK`, `investigation_id FK`, `version_number`, `numeric_result NULL`, `qualitative_result NULL`, `unit NULL`, `result_status`, `reported_at`, `correction_reason NULL`, `recorded_by_user_id`, `created_at`.
- `VIRAL_SEROLOGY`: `serology_id PK`, `patient_id UUID` external, `test_marker` (individual HBsAg, anti-HCV, HIV), `collected_at`, `laboratory_name`, `created_by_user_id`, `created_at`.
- `SEROLOGY_RESULT_VERSION`: `version_id PK`, `serology_id FK`, `version_number`, `result`, `reported_at`, `correction_reason NULL`, `recorded_by_user_id`, `created_at`.
- `CULTURE`: `culture_id PK`, `patient_id UUID` external, `session_id UUID NULL` external to Treatment, `specimen`, `collected_at`, `laboratory_name`, `created_by_user_id`, `created_at`.
- `CULTURE_REPORT_VERSION`: `version_id PK`, `culture_id FK`, `version_number`, `report_status`, `culture_result`, `organism NULL`, `reported_at`, `correction_reason NULL`, `recorded_by_user_id`, `created_at`.
- `CULTURE_SUSCEPTIBILITY`: `susceptibility_id PK`, `report_version_id FK`, `antimicrobial_name`, `interpretation`, `mic_value NULL`, `created_at`. Multiple antimicrobial sensitivities per **specific version**.

**Rules:** manual entries now. Support numeric AND qualitative results; **UNKNOWN ≠ NEGATIVE**. Versioned corrections with reason/actor/date; original never overwritten. Culture patient-owned even without dialysis session. Report status pending/preliminary/final with correction history. Lab reference ranges/abnormal flags, attachments and LIS integrations deferred. Do not automatically interpret or diagnose.

## 9. Reporting & Analytics

Initial **stateless read-only aggregator**, no business database. Reads **authorized owner APIs** rather than DBs; authenticate and audit report generation/export.

- Patient longitudinal view: actual treatments and statuses, weight/BP trends, meds prescribed versus administered, lab/serology/culture history, vascular access, complications, relevant transfusions. Kt/V, URR only when scientifically required inputs and validated calculations are available; no fabricated metric.
- Unit/monthly: planned vs attended/missed appointments; performed completed/terminated sessions; machine-capacity utilization, complications/infections where data support, unsigned/incomplete clinical sheets.
- Every measure has timeframe, denominator and definition. **Missing source/service failure ≠ zero**; disclose stale/partial data. Avoid double counts and unauthorized clinical fields.
- Current approved export: browser **Print / Save as PDF**, proper print styles. Dedicated PDF service, CSV/Excel, scheduled exports and individualized dashboards are future scope.

## 10. Clinical Audit & Governance

**Central table:** `AUDIT_EVENT`: `event_id UUID PK`, `source_service`, `event_category`, `action`, `outcome`, `actor_type`, `actor_user_id UUID NULL` external, `actor_name_snapshot NULL`, `patient_id UUID NULL` external, `entity_type`, `entity_id UUID NULL` external, `reason NULL`, redacted `metadata` JSON, `correlation_id UUID NULL`, `occurred_at`, `received_at`, `created_at`.

**Each producing service's own PostgreSQL:** `OUTBOX_EVENT`: `event_id UUID PK`, `event_type`, `payload` JSON (minimal metadata), `created_at`, `published_at NULL`, `attempt_count`, plus optional retry coordination fields. This table is **NOT in central Audit DB**.

**Transactional outbox delivery:**
1. Clinical write **and** local outbox insert in one PostgreSQL transaction; either both commit or both rollback.
2. Scheduled delivery worker reads pending events and POSTs to protected `/internal/audit/events` using authenticated direct REST. No message broker needed now.
3. Central Audit enforces unique global `event_id` and idempotent ingestion. Retried **same** event acknowledged without duplicate; conflicting reused ID rejected.
4. Mark source-local event delivered **after acknowledgment**; on timeouts/failure retain pending, bounded backoff/retries. This is **at-least-once delivery plus deduplication**, not exactly-once network delivery.
5. Clinical modifications and sensitive record reads/exports audited. Reads need a **separate durable audit event**, since there is no clinical write transaction. For particularly sensitive reads/exports, fail closed if audit recording cannot be persisted before disclosing information.
6. Audit metadata should not replicate full clinical values. Authenticated staff UUID, action, entity, outcome, reason/time/correlation, minimal redacted context.
7. Append-only normal service privileges; no update/delete endpoint. Protected search/export with independent `audit.read`, `audit.export`, `audit.integrity.verify` plus authorized clinical/security scope. Audit reads/exports themselves audited. System admin isn't automatically clinical auditor.
8. Advanced cryptographic anchoring optional future work.

## 11. REST contracts & HTTP behavior

**Existing P0 and staff routes** (verify actual code/payload rather than fabricate):

| Method | Route | Notes |
|---|---|---|
| POST | `/api/patients` | Create; DB identifiers unique, `201` |
| GET | `/api/patients/{id}` | Read |
| GET | `/api/patients?search=...` | Search/pagination |
| GET | `/internal/patients/{id}` | Restricted internal Treatment lookup; not Gateway-public |
| POST | `/api/dialysis-sessions` | P0 legacy planned/performed session |
| GET | `/api/dialysis-sessions/{id}` | P0 retrieve |
| GET | `/api/dialysis-sessions?patientId=...` | P0 list |
| POST | `/api/identity/login` | Staff auth |
| POST | `/api/identity/refresh` | Refresh rotation |
| GET | `/api/identity/me` | Staff profile/effective permissions |
| GET | `/api/identity/sessions` | Own device sessions |
| POST | `/api/identity/sessions/{id}/revoke` | Revoke |
| POST | `/api/treatment-sheets` | Staff draft create |
| GET | `/api/treatment-sheets/{id}` | Staff sheet read |
| GET | `/api/treatment-sheets?patientId=...` | List |
| PUT | `/api/treatment-sheets/{id}` | Unsigned update with revision |
| POST | `/api/treatment-sheets/{id}/sign` | Nurse sign-lock |

**Approved target workflows with route names PROPOSED, not guaranteed implemented:**
- `PATCH /api/patients/{id}/status`; `GET /api/patients/{id}/status-history`.
- `POST /api/prescriptions` (draft), `POST /api/prescriptions/{versionId}/issue` (physician), `POST /api/prescriptions/{versionId}/acknowledgments` (current nurse); `GET /internal/prescriptions/{versionId}` (Treatment validation).
- `POST /api/medications`; `POST /api/medications/{id}/variants`; `POST /api/medication-orders` (required `variantId`).
- `POST /api/schedule-exceptions` (explicit rescheduling); `POST /api/treatment-sheets/{id}/amendments`; `POST /internal/audit/events`; `GET /api/audit/events`; `GET /api/reports/patients/{id}`.

**Patient-to-Treatment protocol:** client through Gateway; Treatment validates staff, discovers Patient via Eureka, sends `GET /internal/patients/{uuid}` using authenticated internal REST; Patient returns only minimal patient reference and lifecycle status. If ACTIVE, Treatment persists DRAFT + local outbox. Unknown/non-ACTIVE → reject `422`; unavailable Patient Service → `503`; **never save a new draft without successful verification** or direct DB fallback. Revalidate on move to IN_PROGRESS. Historical sessions remain after patient inactive.

**Suggested errors**: `200` read/success, `201` created; `400` malformed/incomplete, `401` authentication missing, `403` denied, `404` resource missing, `409` unique conflict/revision mismatch/signed/invalid transition/capacity collision, `422` domain prerequisite/eligibility, `503` unavailable required service. Existing P0 error contracts must be preserved during migration.

**Idempotency** for duplicate-creation requests must be implemented with idempotency keys or equivalent safe mechanism, especially with retry scenarios. Do not silently write duplicate clinical records.

## 12. Principal approved workflows

### Patient validation and Treatment draft

~~~mermaid
sequenceDiagram
  actor Nurse
  participant G as Gateway
  participant T as Treatment
  participant P as Patient
  participant DB as Treatment DB
  Nurse->>G: POST /api/treatment-sheets
  G->>T: Authenticated request
  T->>P: GET /internal/patients/{patientId}
  alt Patient ACTIVE
    P-->>T: Minimal verified reference
    T->>DB: Commit DRAFT and OUTBOX_EVENT atomically
    T-->>Nurse: 201 and session UUID
  else Unknown or ineligible
    P-->>T: 404 or non-ACTIVE
    T-->>Nurse: 422; no insert
  else Patient unavailable
    T-->>Nurse: 503; no insert
  end
~~~

### Physician order and individual acknowledgment

~~~mermaid
sequenceDiagram
  actor Doctor
  actor Nurse
  participant O as Orders
  participant T as Treatment
  Doctor->>O: Create DRAFT version
  Doctor->>O: Issue immutable version
  O-->>Doctor: ISSUED
  Nurse->>O: Read exact version
  Nurse->>O: Acknowledge personally
  Nurse->>T: Start session
  T->>O: Verify issued/current version + nurse acknowledgment
  O-->>T: Status and prescribed parameters
  T->>T: Recheck ACTIVE patient and clinical prerequisites
  T-->>Nurse: Start or reject
~~~

### Nurse sign and post-sign amendment

~~~mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> IN_PROGRESS: Eligible patient, issued Rx, nurse acknowledged
  IN_PROGRESS --> COMPLETED: Finish normally
  IN_PROGRESS --> TERMINATED_EARLY: Stop early with reason
  COMPLETED --> SIGNED_LOCKED: Nurse signed
  TERMINATED_EARLY --> SIGNED_LOCKED: Nurse signed
  SIGNED_LOCKED --> SIGNED_LOCKED: Authorized separate amendment only
~~~

`SIGNED_LOCKED` here is derived from `SESSION_SIGNATURE`; the persistent session status remains COMPLETED/TERMINATED_EARLY. Optimistic concurrency: Nurse A opens revision 3; Nurse B saves revision 4; A signing stale revision 3 → `409` until reload/review. Signed original immutable; amendments preserve old/new value and justification.

### Appointment behavior

- Monday scheduled patient **misses** → Monday MISSED. Patient attends routine Wednesday → Wednesday ATTENDED, Monday stays MISSED.
- Explicit extra Tuesday rescheduling → Tuesday NEW occurrence + `SCHEDULE_EXCEPTION` referencing Monday, capacity checked transactionally. Recurrence unchanged.
- Appointment ATTENDED ≠ Treatment COMPLETED. No fake treatment row on a missed day.

### Outbox delivery

~~~mermaid
sequenceDiagram
  participant T as Treatment
  participant D as Treatment DB
  participant W as Delivery worker
  participant A as Audit Service
  T->>D: One transaction: signature + outbox event
  W->>D: Read pending event
  W->>A: Authenticated internal REST event POST
  alt Success / already ingested
    A-->>W: Acknowledged event_id
    W->>D: Mark delivered
  else Unavailable / timeout
    W->>D: Retain pending; record retry
  end
~~~

## 13. Approval-aware implementation order

**P0 — protected submission fallback:** Retain working Gateway, Eureka, Config, Patient/Treatment, independent Postgres, direct REST, seven-container Compose, existing tests and original FastAPI baseline. No changes jeopardizing P0.

**P1 — authenticated staff slice:** Identity/RBAC/device sessions, JWT checks, staff-mode Patient + Treatment screens, nurse sign/lock and source-local transactional audit. Verified subset according to 21 Dec progress; inspect current HEAD again.

**P2 — remaining prioritized development:**
1. **Orders first**: own DB + migrations; draft/version/issue/supersede/discontinue, physician-only issuance; per-nurse version acknowledgment; Treatment validates version on start. Then structured medication → variant → orders/catalog workflow.
2. **Scheduling**: own DB, rooms/machine counts, recurrence/occurrences, missed/explicit replacement, capacity concurrency, treatment occurrence linkage.
3. **Patient/Treatment completion**: patient lifecycle status/history, medical history, remaining clinical sheet child entities, amendment control; migration without data loss.
4. **Central Audit**: ingest, idempotency/retry/outbox, scoped search/export, read auditing.
5. **Laboratory**: manual result versioning for lab, viral serology, culture and susceptibility.
6. **Reporting**: authorized stateless composition, longitudinal/unit reports and browser print.

**P3 submission:** One PDF with correct page requirements; mandatory 2+7+6+5 video; actual Docker Desktop run on presentation machine; public links and verified evidence. Prioritize a complete, honest two-service submission over an unstable, partly implemented eight-service demonstration.

## 14. Required acceptance tests

| Component | Acceptance evidence |
|---|---|
| P0 | Maven reactor; patient/session create+read; identifier uniqueness; failed unknown patient lookup; Eureka discovery; Config output; Gateway routing; independent PostgreSQL tables; Linux Compose demo; legacy FastAPI tests |
| Identity | Nurse granted correct actions; physician cannot nurse-sign; system admin denied clinical access; direct-port auth enforced; refresh rotation/session revocation; grant DENY priority |
| Patient | Required identifiers/DOB; ACTIVE validation; controlled state + immutable history; inactive patients' historical data retained |
| Treatment | DRAFT allowed before Rx; IN_PROGRESS requires eligible patient/issued Rx/current nurse acknowledgment; unique signature; unsigned revision check; stale `409`; signed immutability; documented early-stop missing measurements |
| Orders | New version preserves old; global ISSUED status independent from nurse acknowledgments; (version,nurse) unique; strength/dose separated; variant FK NOT NULL; controlled catalog addition |
| Scheduling | No simultaneous last-slot overbooking; Monday MISSED + Wednesday ATTENDED unchanged; explicit replacement linked; historic recurring versions preserved |
| Laboratory | Numeric + qualitative, explicit UNKNOWN, corrected immutable versions, cultures with multiple susceptibility rows per report version |
| Audit | Mutation+outbox atomic; retry after outage; event ID deduplication; protected scoped audit read/export; sensitive data redacted |
| Reporting | No direct foreign DB access, source unavailable ≠ zero, denominators correct, usable print layout and read/export audit |
| Release | Frontend typecheck/build, Maven, live Compose smoke (base and staff when changed), security/secret scan, synthetic data, real Docker Desktop evidence/video |

Relevant repository commands (use full documented environment and staff setup in `microservices/README.md`):

~~~sh
mvn -B -ntp -f microservices/pom.xml verify
docker compose -f microservices/compose.yml up --build --wait --wait-timeout 240
python microservices/scripts/demo.py
docker compose -f microservices/compose.yml down
python scripts/public_release_check.py
~~~

For staff mode additionally use documented staff Compose, `microservices/scripts/staff_demo.py`, frontend typecheck/build, browser test. Do not run destructive volume deletion. Record actual test environment (Linux CI vs native Windows vs Docker Desktop).

## 15. Codex handoff format and changes policy

On each milestone, report: **(a)** approved rules implemented; **(b)** files/DB migrations/REST endpoints changed; **(c)** what is still only designed; **(d)** commands run and results/CI/commit/environment; **(e)** security, interoperability and backwards compatibility impacts; **(f)** remaining decision needs. Update `docs/IMPLEMENTATION_PROGRESS.md` with observed evidence only. Do not claim “all eight microservices complete” from diagrams, placeholders, local outboxes or untested flows.

**Superseded content elsewhere:**
- Old `PRESCRIPTION_VERSION.status = ACKNOWLEDGED`: **wrong**; acknowledgments per nurse in separate table and global ISSUED status persists.
- Flat `MEDICATION_CATALOG` with optional order medication ID: **wrong**; use mandatory `MEDICATION_ORDER.variant_id` to `MEDICATION_VARIANT` to `MEDICATION`.
- `SCHEDULE_OCCURRENCE.treatment_session_id`: remove; association owned by Treatment's `schedule_occurrence_id`.
- Incorrect video timing: use professor's 2/7/6/5.
- P0 `PLANNED` sessions are baseline compatibility, **not** proof of final Scheduling ownership.
- Source-local audit events are not the central audit ingestion/search service.

**Explicitly DEFERRED** unless user changes scope: full production clinical deployment/certification, medical decision recommendations, patient merge, individual machine tracking, complete hospital multi-tenancy, MFA/SSO, automatic lab interpretations/reference ranges, LIS integration/uploads, full FHIR API, dedicated server PDF/CSV/Excel/scheduled exports, cryptographic audit anchoring, speculative additional services.

---

**This is the frozen user-approved design contract.** A compliant implementation may be partial and honestly documented; it must not silently contradict these clinical, security, ownership or submission decisions.
