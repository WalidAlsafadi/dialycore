# Synthetic demonstration data and RBAC

This dataset is for the local academic deployment. It uses 32 fictional patients with the reserved synthetic hospital and government identifier ranges beginning at `DEMO-HOSP-942100` and `DEMO-GOV-94210000`. It reuses the fictional name and blood-group literals from the legacy generator. The original SQLite data, account passwords and clinical records stay separate.

The seed creates 16 longitudinal examples and a further 16 registry examples. The longitudinal cohort spans November and December 2026, with future appointment fixtures in January 2027. Treatments carry measured-value fixtures, issued prescription snapshots and individual nurse acknowledgments. The booked Monday missed appointments remain separate from attended Wednesday appointments. Scheduling owns attendance and replacement records, and Treatment owns the performed sheets and signatures. Orders owns the catalog, strength variants and prescribed dose. Laboratory maintains both original and corrected versions with their own susceptibility findings. These records contain fictional values for demonstrating software behavior and do not represent dosing, interpretation or treatment recommendations.

## Accounts and permissions

Use the existing synthetic accounts seeded by the unified deployment. Retrieve the three passwords privately from `%LOCALAPPDATA%\DialyCore\stack.env`, or the equivalent private configuration directory on Linux. The keys are `DEMO_ADMIN_PASSWORD`, `DEMO_PHYSICIAN_PASSWORD` and `DEMO_NURSE_PASSWORD`. The seed reads effective permissions from `/api/identity/me` and never writes staff grants or credentials.

| Existing account | Seeded role and its grants | Additional grants with the deployment's explicit `--demo-permissions` option |
|---|---|---|
| `demo-admin`, Demo Administrator | `SYSTEM_ADMIN` grants `identity.staff.manage` | None |
| `demo-physician`, Demo Physician | `PHYSICIAN` grants `patient.read`, `treatment.read`, `orders.read`, `orders.issue` | `orders.catalog.approve`, `laboratory.read`, `laboratory.correct`, `laboratory.serology.read`, `laboratory.serology.correct`, `laboratory.culture.read`, `laboratory.culture.correct` |
| `demo-nurse`, Demo Nurse | `NURSE` grants `patient.read`, `patient.create`, `treatment.read`, `treatment.write`, `treatment.sign`, `orders.read`, `orders.acknowledge` | `scheduling.read`, `scheduling.book`, `scheduling.outcomes`, `scheduling.resources`, `orders.catalog.submit`, `laboratory.read`, `laboratory.create`, `laboratory.serology.read`, `laboratory.serology.create`, `laboratory.culture.read`, `laboratory.culture.create` |

Identity stores an account's display name and optional email on the existing staff-account record. The deployed REST API exposes authentication, the caller's profile and session management. Staff creation, profile editing, role assignment and an audited grant-management API are absent. Scheduler, Laboratory Technician and Medication Catalog Manager are therefore proposed categories, with duties represented by the existing narrowly granted synthetic accounts. This is a demonstration matrix. The existing many-to-many schema and per-user overrides remain the underlying model.

## Run order

Run from the repository root, with the unified local project running on port 3000 and the three synthetic accounts present. Each step depends on the one before it.

1. Start the stack with the local demonstration grants. On a new deployment, `--initialize --demo-permissions` also marks it as synthetic. [Unified deployment guide](../microservices/FULL_STACK.md)
2. For a deployment that existed before the marker, review it and mark it once. See [Synthetic environment guard](#synthetic-environment-guard).
3. Seed the base cohort.
4. Apply the clinical grant plan.
5. Run the verification.

```powershell
python -B microservices/scripts/demo_guard.py mark --local-demo
```

```powershell
python -B microservices/scripts/demo_data.py --apply --local-demo
```

```powershell
python -B microservices/scripts/final_demo_rbac.py --apply --local-demo
```

```powershell
python -B microservices/scripts/final_demo_check.py --local-demo
```

`demo_data.py --dry-run` and `final_demo_rbac.py --dry-run` make no connections or writes. `demo_data.py --verify --local-demo` rechecks the seeded records. To use a separate external configuration directory, add `--config-dir PATH`.

## Synthetic environment guard

Every write by these tools requires all of the following, and refuses otherwise:

- a local Docker socket, and the frontend of the selected Compose project on its expected loopback port;
- a deployment marker stored in the Identity database that matches `synthetic-deployment.json` in the private configuration directory, for the same Compose project;
- exactly the three demonstration staff accounts, active, each with its expected display name and single role;
- no patient record outside the reserved `DEMO-` hospital and government identifier namespace.

Run `demo_guard.py mark --local-demo` only when you know the deployment holds synthetic data. The marker records your declaration, and that declaration is the main control. The identifier check is a second line only: the current Patient schema already rejects identifiers outside the `DEMO-` format, and neither can prove that names or free text are fictional. If the command refuses, do not delete records or accounts. Use a separate empty deployment instead.

`demo_guard.py check --local-demo` reports the current state without writing.

## Clinical and Reporting grants

The clinical plan adds these account-level overrides to the matrix above. Role definitions and ordinary deployment grants do not change.

| Account | Additional permissions |
|---|---|
| `demo-admin` | No clinical or Reporting overrides. |
| `demo-physician` | `patient.lifecycle.read`, `patient.lifecycle.write`, `patient.clinical.read`, `patient.clinical.write`, `treatment.access.read`, `treatment.access.approve`, `treatment.access.manage`, `treatment.session-events.read` |
| `demo-nurse` | `patient.lifecycle.read`, `patient.clinical.read`, `treatment.access.read`, `treatment.access.use`, `treatment.session-events.read`, `treatment.session-events.record` |

Each added override is written together with a receipt and an Identity audit row that names the permission. Existing overrides, including explicit denies, are never changed.

```powershell
python -B microservices/scripts/final_demo_rbac.py --revoke --local-demo
```

`--revoke` removes every override that holds an open receipt, including those added by `--demo-permissions` and `--demo-reporting`, and confirms the removal. Add `--reporting` to remove only the Reporting grants. Overrides created before receipts existed have none and are left in place.

Reporting stays opt-in. `--apply --reporting` adds the three nurse grants until revoked. `final_demo_check.py --local-demo --reporting` instead adds them temporarily and removes them. If that run is killed, the next run of any of these tools removes the temporary grants first.

## What the verification does

The check extends the private journal with a small fixture set: one medical condition, allergy, surgery and emergency contact, one explicit no-known-allergies declaration, one inactive status-history record, two vascular accesses of which one is ended, and one linked complication and intervention on a signed Treatment sheet. It leaves one draft linked to a cancelled appointment. Search `DEMO-HOSP-942100` for the clinical and vascular records, `942101` and `942102` for the UNKNOWN and NO_KNOWN_ALLERGIES states, and `942103` for history after inactivation. `942190` is used only for the concurrent primary-access check and is returned to the same primary access afterwards.

Each run also signs in, exercises per-device revocation, and then revokes every session the tooling opened.

`--outages` stops and restores Scheduling, and Audit when combined with `--reporting`. It is refused unless the deployment was marked disposable, which is only possible for an empty, isolated Compose project.

### Workload registration

The existing Treatment certificate is checked in Identity before the clinical verification. `scheduling.attendance.confirm` is a certificate-bound workload scope. Staff use `scheduling.read` to view appointments and `treatment.write` to link a draft.

## Isolated integration check

`integration_check.py` builds a second stack, runs every step above twice, checks DENY preservation, recovery of interrupted grants, outage restoration and idempotency, then stops the stack. It needs about 4 GB of free Docker memory. CI runs it in the `demo-tooling-integration` job.

```powershell
$env:DIALYCORE_PROJECT = "dialycore-itest"; $env:DIALYCORE_FRONTEND_PORT = "3100"; python -B microservices/scripts/integration_check.py "$env:LOCALAPPDATA\DialyCore-itest\config"
```

Run the unit tests with `python -B -m unittest discover -s microservices/scripts -p "test_*.py" -v`.

## Reruns and recovery

Keep the private `dialycore-academic-cohort-v1.json` manifest with the volumes and signing material. It records synthetic operations, responses and owning UUIDs, and is bound to the three staff identities. It contains no passwords or tokens. `demo-sessions.json` holds only session identifiers so that an interrupted run's sessions can be revoked later. Patient registration recovers only an exact demographic match at the reserved identifier. Supported writes reuse deterministic idempotency keys. For state transitions without keys, the seed consults the owner and uses the current state or a revision check.

If a run is interrupted, rerun the same command with the same configuration. A killed process can leave a `.lock` file beside the manifest. Remove only that stale lock after checking the process has exited. When a fixture cannot be replayed safely, the script stops at the named operation. Keep existing patient and clinical records in place. Resetting this cohort in the shared project is unsupported.

## Scope and limitations

- The initial local-demo deployment configures Scheduling, Laboratory, and catalog permissions. The separate final clinical plan supplies the sensitive Patient and Treatment grants shown above. Audited staff administration and patient-specific ABAC remain pending.
- Reporting grants remain unassigned by default. The seed tests the denial on the baseline and verifies source records through their own authorized APIs. Existing `--demo-reporting` remains a separate opt-in. Patient-specific ABAC remains unimplemented.
- Successful Treatment clinical writes feed Central Audit via the existing worker. Other owners retain their local audit records under the currently implemented delivery model. The seeder never inserts into a database.
- The published frontend checkpoint may not expose all owner records. Reporting and Patient History UI development is separate.

See [implementation progress](IMPLEMENTATION_PROGRESS.md) for the generated counts and live verification.

## Full synthetic unit

`microservices/scripts/realistic_data.py` loads a larger, varied unit (staff, patients and every module's history)
into a separate synthetic deployment, through the services only. See [REVIEW_BUILD.md](REVIEW_BUILD.md).
