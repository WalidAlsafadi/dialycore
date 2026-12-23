# Architecture

This describes what is implemented. Planned work is listed separately at the end. The design baseline is the
[approved contract](APPROVED_IMPLEMENTATION_CONTRACT.md).

## Runtime

The unified deployment is Compose project `dialycore`: Nginx, Gateway, Config Server, Eureka, eight Spring services
and seven PostgreSQL containers. Only Nginx publishes a port, on loopback.

```mermaid
flowchart TB
  B[Browser] -->|HTTP, loopback| N[Nginx: React build]
  N -->|/api| G[Gateway]
  subgraph backplane
    G
    C[Config Server]
    E[Eureka]
    I[Identity]
    P[Patient]
    T[Treatment]
    S[Scheduling]
    O[Orders]
    L[Laboratory]
    R[Reporting]
    A[Audit]
  end
  I --- IDB[(identity)]
  P --- PDB[(patient)]
  T --- TDB[(treatment)]
  S --- SDB[(scheduling)]
  O --- ODB[(orders)]
  L --- LDB[(laboratory)]
  A --- ADB[(audit)]
```

Each database sits on its own internal network that only its owning service joins.

## Communication

All calls are synchronous REST. There is no message broker.

| Caller | Callee | Purpose | Authentication |
|---|---|---|---|
| Every business service | Identity | Current permissions of the caller, on each request | Caller's staff token |
| Treatment, Scheduling, Orders, Laboratory | Patient | Verify the patient exists and may be used | Caller's staff token |
| Treatment | Orders | Verify the issued prescription and the nurse's acknowledgment | Caller's staff token |
| Treatment | Scheduling | Look up an appointment being linked | Mutual TLS and a certificate-bound workload token |
| Treatment worker | Scheduling | Confirm attendance after a session starts | Mutual TLS and a certificate-bound workload token |
| Treatment worker | Audit | Deliver audit events | Mutual TLS and a certificate-bound workload token |
| Reporting | Treatment, Scheduling and other owners | Read report sources | Caller's staff token |
| Reporting | Audit | Record the report before disclosing it | Pinned client certificate and staff token |

The Gateway routes `GET /api/audit/events` to Audit; ingestion stays on the mutual TLS port and is not routed.

A required dependency that is unavailable produces `503`. It is never treated as empty data.

## Consistency

- A clinical write and its local audit row share one database transaction.
- Creation requests carry an `Idempotency-Key`. The claim is stored in the same transaction as the write, so a
  failed request leaves no claim.
- Treatment sheets use a revision number; a stale update or signature returns `409`.
- Capacity is counted while holding a table lock inside the booking transaction.
- Attendance and audit delivery are asynchronous, retried, and de-duplicated by event identifier.

## A treatment session

```mermaid
sequenceDiagram
  actor N as Nurse
  participant T as Treatment
  participant O as Orders
  participant S as Scheduling
  participant A as Audit
  N->>T: Create draft (patient verified)
  N->>T: Start, naming a prescription version
  T->>O: Issued version and this nurse's acknowledgment?
  T-->>N: In progress
  T--)S: Attendance confirmation (worker)
  N->>T: Complete, then sign and lock
  T--)A: Audit events (worker)
```

## Not built

Account creation, password management, audit export, audit delivery from Patient, Scheduling, Orders, Laboratory and
Identity, patient-specific access control, reactivation workflow, FHIR interfaces and high availability. The older
[overview](architecture/overview.md), [decisions](architecture/decisions.md) and [ERD](architecture/erd.md) describe
the [legacy application](LEGACY_APPLICATION.md).
