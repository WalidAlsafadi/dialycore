# API

All client requests go to `/api` through Nginx and the Gateway. Send `Authorization: Bearer <access token>`.
Requests and responses are JSON. Errors use Problem Details: `400` invalid, `401` not signed in, `403` not
permitted, `404` missing, `409` conflict, `422` a prerequisite is not met, `503` a required service is unavailable.

Where marked **key**, the `Idempotency-Key` header (a UUID) is required or honoured. Repeating a request with the
same key returns the original record; the same key with different data returns `409`.

Request bodies are defined by the records in each service's source, which is authoritative.

## Identity

| Method and path | Permission |
|---|---|
| `POST /api/identity/login`, `POST /api/identity/refresh` | none |
| `GET /api/identity/me`, `GET /api/identity/sessions`, `POST /api/identity/sessions/{id}/revoke` | signed in, own sessions |
| `GET /api/identity/staff`, `/permissions`, `/staff-changes` | `identity.staff.manage` |
| `PUT /api/identity/staff/{id}/permissions/{code}` `{effect: ALLOW\|DENY\|DEFAULT, reason}` | `identity.staff.manage`, not your own account |
| `PUT /api/identity/staff/{id}/active` `{active, reason}` | `identity.staff.manage`, not your own account |

Five failed sign-ins for one username within five minutes return `429` for five minutes.

## Audit

| Method and path | Permission |
|---|---|
| `GET /api/audit/events?patientId=&actorUserId=&action=&from=&to=&limit=&offset=` | `audit.read` (no role has it) |

Newest first, at most 100 per page. Every successful search is recorded as `AUDIT_EVENTS_READ`.

## Patient

| Method and path | Permission |
|---|---|
| `GET /api/patients?search=&limit=&offset=`, `GET /api/patients/{id}` | `patient.read` |
| `POST /api/patients` | `patient.create` |
| `GET .../{id}/status`, `GET .../status-history` | `patient.lifecycle.read` |
| `PATCH .../{id}/status` | `patient.lifecycle.write` |
| `GET .../medical-conditions`, `allergies`, `allergy-status`, `surgery-history`, `emergency-contact` | `patient.clinical.read` |
| `POST` (**key**), `PATCH`, `PUT` on the same resources | `patient.clinical.write` |

## Treatment

| Method and path | Permission |
|---|---|
| `GET /api/treatment-sheets?patientId=`, `GET .../{id}`, `GET .../{id}/attendance-delivery` | `treatment.read` |
| `POST /api/treatment-sheets` (**key**), `PUT .../{id}` | `treatment.write` |
| `POST .../{id}/sign` | nurse role and `treatment.sign` |
| `GET`, `POST` (**key**) `.../{id}/complications` and `.../interventions` | `treatment.session-events.read`, `.record` |
| `GET /api/vascular-accesses?patientId=`, `.../{id}`, `.../primary` | `treatment.access.read` |
| `POST /api/vascular-accesses` (**key**) | `treatment.access.approve` |
| `PUT .../{id}/primary`, `PUT .../{id}/end` | `treatment.access.manage` |
| `GET`, `POST /api/dialysis-sessions` | `treatment.read`, `.write` (earlier two-service milestone) |

## Scheduling

| Method and path | Permission |
|---|---|
| `GET` on `schedule-rooms`, `recurring-schedules`, `schedule-occurrences`, `schedule-exceptions` | `scheduling.read` |
| `POST /api/schedule-rooms`, `.../{id}/capacity-overrides` (**key**) | `scheduling.resources` |
| `POST /api/recurring-schedules`, `/api/schedule-occurrences`, `/api/schedule-exceptions` (**key**) | `scheduling.book` |
| `PATCH /api/schedule-occurrences/{id}/status` (**key**) | `scheduling.outcomes` |

## Orders

| Method and path | Permission |
|---|---|
| `GET /api/prescriptions`, `.../{versionId}`, `GET /api/medication-orders` | `orders.read` |
| `POST /api/prescriptions` (**key**), `.../issue`, `.../discontinue` | physician role and `orders.issue` |
| `POST .../acknowledgments` | nurse role and `orders.acknowledge` |
| `POST /api/medications`, `.../variants` (**key**) | `orders.catalog.submit` |
| `POST .../activation` | `orders.catalog.approve` |
| `POST /api/medication-orders` (**key**), `.../discontinue`, `.../substitutions` (**key**) | physician role and `orders.issue` |

## Laboratory

`/api/lab-investigations`, `/api/viral-serologies` and `/api/lab-cultures` share one shape: create (**key**), list
by patient, read, add a result or report (**key**), and `.../{version}/corrections` (**key**). Permissions are
`laboratory.*`, `laboratory.serology.*` and `laboratory.culture.*` with `read`, `create` and `correct`.

## Reporting

| Method and path | Permission |
|---|---|
| `GET /api/reports/patients/{id}`, `.../history/{section}/{parent}` | `reporting.patient.read` |
| `POST /api/reports/patients/{id}/print` | also `reporting.export` |
| `GET /api/reports/unit/monthly/{yyyy-MM}` | `reporting.unit.read` |
| `POST .../print` | also `reporting.export` |

Each report section also requires the owner's read permission.

Paths under `/internal` are for service-to-service calls and are not routed by the Gateway.
