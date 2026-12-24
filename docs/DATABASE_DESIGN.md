# Database design

Each owning service has its own PostgreSQL 16 database and credentials, migrated by Flyway from
`microservices/<service>/src/main/resources/db/migration`. No service reads another's database, and there are no
foreign keys across databases. A reference to another service's record is a plain UUID, verified through that
service's API when written.

| Database | Tables |
|---|---|
| Identity | `staff_accounts`, `staff_roles`, `permissions`, `staff_account_roles`, `role_permissions`, `staff_permission_overrides`, `device_sessions`, `identity_audit_outbox`, `workload_principal`, `workload_credential`, `workload_credential_scope`, `synthetic_deployment_marker`, `demo_grant_receipt` |
| Patient | `patients`, `patient_status_history`, `medical_condition`, `allergy`, `surgery_history`, `emergency_contact`, `patient_clinical_request`, `outbox_event` |
| Treatment | `dialysis_sessions`, sheet, attendance, vascular access, session event and audit outbox tables |
| Scheduling | `room`, `room_capacity_override`, `recurring_schedule`, `schedule_slot`, `schedule_occurrence`, `schedule_exception`, `treatment_attendance_receipt`, `scheduling_request`, `outbox_event` |
| Orders | `dialysis_prescription`, `prescription_version`, `prescription_acknowledgment`, `medication`, `medication_variant`, `medication_order`, `medication_substitution`, `order_request`, `outbox_event` |
| Laboratory | `lab_investigation`, `lab_result_version`, `viral_serology`, `serology_result_version`, `culture`, `culture_report_version`, `culture_susceptibility`, `outbox_event` |
| Audit | `audit_event` |

```mermaid
erDiagram
  staff_accounts ||--o{ staff_account_roles : has
  staff_roles ||--o{ role_permissions : grants
  staff_accounts ||--o{ staff_permission_overrides : overrides
  staff_accounts ||--o{ device_sessions : opens
  patients ||--o{ patient_status_history : records
  patients ||--o{ allergy : has
  recurring_schedule ||--o{ schedule_slot : defines
  room ||--o{ schedule_slot : hosts
  schedule_slot ||--o{ schedule_occurrence : produces
  dialysis_prescription ||--o{ prescription_version : versions
  prescription_version ||--o{ prescription_acknowledgment : acknowledged_by
  lab_investigation ||--o{ lab_result_version : versions
  culture_report_version ||--o{ culture_susceptibility : lists
```

## Constraints that protect history

- One issued version per prescription, by partial unique index.
- One open recurring schedule per patient, and one appointment per slot and date.
- One current primary vascular access per patient.
- One treatment sheet per appointment.
- `audit_event` rejects `UPDATE`, `DELETE` and `TRUNCATE` by trigger.
- Results are corrected by inserting a new version that keeps the original.

The legacy SQLite schema, defined in `backend/app/db/models.py`, belongs to the FastAPI application only.
