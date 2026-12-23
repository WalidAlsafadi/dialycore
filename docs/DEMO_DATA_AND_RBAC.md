# Synthetic demonstration data and RBAC

This dataset is for the local academic deployment. It uses 32 fictional patients with the reserved synthetic hospital and government identifier ranges beginning at `DEMO-HOSP-942100` and `DEMO-GOV-94210000`. It reuses the fictional name and blood-group literals from the legacy generator. The original SQLite data, account passwords and clinical records stay separate.

The seed creates 16 longitudinal examples and a further 16 registry examples. The longitudinal cohort spans November and December 2026, with future appointment fixtures in January 2027. Treatments carry measured-value fixtures, issued prescription snapshots and individual nurse acknowledgments. The booked Monday missed appointments remain separate from attended Wednesday appointments. Scheduling owns attendance and replacement records, and Treatment owns the performed sheets and signatures. Orders owns the catalog, strength variants and prescribed dose. Laboratory maintains both original and corrected versions with their own susceptibility findings. These records contain fictional values for demonstrating software behavior and do not represent dosing, interpretation or treatment recommendations.

## Accounts and permissions

Use the existing synthetic accounts seeded by the unified deployment. Retrieve the three passwords privately from `%LOCALAPPDATA%\DialyCore\stack.env`, or the equivalent private configuration directory on Linux. The keys are `DEMO_ADMIN_PASSWORD`, `DEMO_PHYSICIAN_PASSWORD` and `DEMO_NURSE_PASSWORD`. The seed obtains the current effective permissions from `/api/identity/me` and never writes staff grants or credentials.

| Existing account | Seeded role and its grants | Additional grants with the deployment's explicit `--demo-permissions` option |
|---|---|---|
| `demo-admin`, Demo Administrator | `SYSTEM_ADMIN` grants `identity.staff.manage` | None |
| `demo-physician`, Demo Physician | `PHYSICIAN` grants `patient.read`, `treatment.read`, `orders.read`, `orders.issue` | `orders.catalog.approve`, `laboratory.read`, `laboratory.correct`, `laboratory.serology.read`, `laboratory.serology.correct`, `laboratory.culture.read`, `laboratory.culture.correct` |
| `demo-nurse`, Demo Nurse | `NURSE` grants `patient.read`, `patient.create`, `treatment.read`, `treatment.write`, `treatment.sign`, `orders.read`, `orders.acknowledge` | `scheduling.read`, `scheduling.book`, `scheduling.outcomes`, `scheduling.resources`, `orders.catalog.submit`, `laboratory.read`, `laboratory.create`, `laboratory.serology.read`, `laboratory.serology.create`, `laboratory.culture.read`, `laboratory.culture.create` |

Identity stores an account's display name and optional email on the existing staff-account record. The deployed REST API exposes authentication, the caller's profile and session management. Staff creation, profile editing, role assignment and an audited grant-management API are absent. Scheduler, Laboratory Technician and Medication Catalog Manager are therefore proposed categories, with duties represented by the existing narrowly granted synthetic accounts. This is a demonstration matrix. The existing many-to-many schema and per-user overrides remain the underlying model.

### Opt-in final clinical overrides

The final plan adds the following account-level grants to the preceding matrix. The role definitions and ordinary deployment grants remain as listed above.

| Account | Additional permissions |
|---|---|
| `demo-admin` | No clinical or Reporting overrides. |
| `demo-physician` | `patient.lifecycle.read`, `patient.lifecycle.write`, `patient.clinical.read`, `patient.clinical.write`, `treatment.access.read`, `treatment.access.approve`, `treatment.access.manage`, `treatment.session-events.read` |
| `demo-nurse` | `patient.lifecycle.read`, `patient.clinical.read`, `treatment.access.read`, `treatment.access.use`, `treatment.session-events.read`, `treatment.session-events.record` |

```powershell
python -B microservices/scripts/final_demo_rbac.py --dry-run
python -B microservices/scripts/final_demo_rbac.py --apply --local-demo
python -B microservices/scripts/final_demo_check.py --local-demo
```

Apply validates the existing synthetic accounts through Identity and uses the local Identity-owned provisioning connection. It reports effective permissions and newly inserted overrides, preserves explicit denies, and writes an Identity audit row for each inserted override in the same statement. Existing audit rows identify the affected staff account and local operation. The CLI reports individual permission names because the current outbox has no permission-metadata field.

The check extends the existing private journal with a small fixture set. It adds one medical condition, allergy, surgery and emergency contact, one explicit no-known-allergies declaration and one inactive status-history record. It registers two accesses, ends one, and records one linked complication and intervention on a new signed Treatment sheet. It leaves a second draft linked to a cancelled appointment for the denied-start example. Search `DEMO-HOSP-942100` for the clinical and vascular records. `DEMO-HOSP-942101` and `DEMO-HOSP-942102` demonstrate UNKNOWN and NO_KNOWN_ALLERGIES, and `DEMO-HOSP-942103` demonstrates historical access after inactivation.

Reporting remains separately opt-in. `final_demo_rbac.py --dry-run --reporting` shows its three nurse grants. To test patient, monthly and print preparation and clean up only grants added by the test, use `final_demo_check.py --local-demo --reporting`. Add `--outages` for targeted Scheduling and Audit stops and restarts. Run those checks on the local synthetic stack when it can briefly tolerate those service interruptions. The ordinary check does not stop services.

### Workload registration

The existing Treatment certificate is checked in Identity before the clinical verification. `scheduling.attendance.confirm` is a certificate-bound workload scope. Staff use `scheduling.read` to view appointments and `treatment.write` to link a draft. The shared check proves lookup and attendance token issuance, refusal of the Audit-purpose credential for attendance and Scheduling's certificate binding. Revocation and repeated delivery are exercised in the isolated Linux regression so the shared certificate and working attendance configuration remain intact.

## Run the seed

From the repository root, with the unified local project running on port 3000:

```powershell
python -B microservices/scripts/demo_data.py --dry-run
python -B microservices/scripts/demo_data.py --apply --local-demo
python -B microservices/scripts/demo_data.py --verify --local-demo
```

The dry run makes no connections or writes. Apply requires explicit `--local-demo`, a local Docker socket, the unified project's frontend published on `127.0.0.1:3000` and its existing private configuration. To use a separate external configuration directory, add `--config-dir PATH`. If the optional Scheduling, Laboratory and catalog grants are absent and you want to seed those sections, enable the existing local-only `--demo-permissions` deployment option before the initial apply. [Unified deployment guide](../microservices/FULL_STACK.md)

For a walkthrough, search for `DEMO-HOSP-942100` as the nurse. This patient has treatments in November and December, separately recorded Monday and Wednesday appointment outcomes, two prescription versions, medication course history, and original and corrected Laboratory, Serology and Culture data.

Run the focused regression checks with `python -B -m unittest discover -s microservices/scripts -p test_demo_data.py -v`.

## Reruns and recovery

Keep the private `dialycore-academic-cohort-v1.json` manifest with the volumes and signing material. It records synthetic operations, responses and owning UUIDs, and is bound to the three authenticated staff identities. It contains no passwords or tokens. Patient registration recovers only an exact demographic match at the reserved identifier. Supported writes reuse deterministic idempotency keys. For state transitions without keys, the seed consults the owner and uses the current state or a revision check. Completed operations are skipped. Staff sessions and audited reads can still create normal audit activity on verification.

If a run is interrupted, rerun the same command with the same configuration and permission set. A crashed process can leave a `.lock` file beside the manifest. Remove only that stale lock after checking the seeder has exited. Keep the manifest so it can reconcile the last request. When a fixture cannot be replayed safely, the script stops at the named operation. Check the owner API before changing a pending receipt. Keep existing patient and clinical records in place. Resetting this cohort in the shared project is unsupported. Use a separate isolated Docker engine and a private configuration for a disposable dataset.

## Scope and limitations

- The initial local-demo deployment configures Scheduling, Laboratory, and catalog permissions. The separate final clinical plan supplies the sensitive Patient and Treatment grants shown above. Audited staff administration and patient-specific ABAC remain pending.
- Reporting grants remain unassigned by default. The seed tests the denial on the baseline and verifies source records through their own authorized APIs. Existing `--demo-reporting` remains a separate opt-in. Patient-specific ABAC remains unimplemented.
- Successful Treatment clinical writes feed Central Audit via the existing worker. Other owners retain their local audit records under the currently implemented delivery model. The seeder never inserts into a database.
- The published frontend checkpoint may not expose all owner records. Reporting and Patient History UI development is separate.

See [implementation progress](IMPLEMENTATION_PROGRESS.md) for the generated counts and live verification.
