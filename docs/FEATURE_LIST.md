# Feature list, revised

Status of the DialyCore features in the Spring Boot system. "Partial" names what is missing. The
[approved contract](APPROVED_IMPLEMENTATION_CONTRACT.md) describes the intended design.

| Area | Feature | Status | Service |
|---|---|---|---|
| Staff | Sign-in, rotating device sessions, per-session revocation, sign-in throttling | Built | Identity |
| Staff | Roles with per-account allow and deny, account activation | Built | Identity |
| Staff | Account creation, password reset, MFA | Not built | Identity |
| Patient | Registration and search with unique identifiers | Built | Patient |
| Patient | Lifecycle status with history | Partial: reactivation is refused pending a review workflow | Patient |
| Patient | Conditions, allergies, surgeries, emergency contact | Built | Patient |
| Treatment | Planned and performed sessions | Built | Treatment |
| Treatment | Treatment sheets, revision checks, nurse sign-and-lock | Partial: no amendment after signature | Treatment |
| Treatment | Complications, interventions, vascular access history | Built | Treatment |
| Orders | Versioned prescriptions with per-nurse acknowledgment | Built | Orders |
| Orders | Medication catalog, variants and orders | Partial: no administration records | Orders |
| Scheduling | Rooms, capacity, recurrence, missed, cancelled and rescheduled appointments | Built | Scheduling |
| Laboratory | Investigations, viral serology and cultures with versioned corrections | Built | Laboratory |
| Reporting | Patient history and monthly unit reports | Partial: no dashboards or server-side PDF | Reporting |
| Audit | Append-only central events with search | Partial: not fed by every service; no export | Audit |
| Platform | Gateway, Eureka, Config Server, database per service, Docker Compose | Built | Platform |
| Integration | HL7 FHIR | Not built | |
