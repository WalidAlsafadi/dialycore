# Demonstration procedure

Synthetic data only. Screen-by-screen steps are in the
[frontend walkthrough](../frontend/FINAL_DEMO_WALKTHROUGH.md). This page gives the preparation commands and states
what can and cannot be shown.

## Prepare

1. Start the stack. [Deployment](DEPLOYMENT.md)
2. Mark, seed, grant and verify, in that order. [Demo data and permissions](DEMO_DATA_AND_RBAC.md#run-order)
3. Sign in once as each account and open every menu.

## Coverage of the requested steps

| Step | How it is shown |
|---|---|
| Start the application | `full_stack.py start`, then `docker ps` |
| Administrator sign-in | The screen shows that the administrator has no clinical workspace |
| Manage staff and permissions | **No screen or API exists.** Show `final_demo_rbac.py --apply` and `--revoke`, which change demonstration overrides and write named audit rows |
| Physician sign-in, find a patient | Patients screen, search `DEMO-HOSP-942100` |
| Clinical records | Clinical record tab |
| Vascular access | Vascular access tab |
| Treatment records | New treatment sheet as nurse, sign and lock |
| Appointments and schedules | Scheduling screen |
| Medications and prescriptions | Prescriptions and Medications screens |
| Laboratory records | Laboratory screens, including a correction |
| Reports | Reporting, after the opt-in Reporting grants |
| Audit history | **No screen or API exists.** See the note below |

Audit history can only be shown from the database by the operator, and only Treatment changes and Reporting reads
reach the central store:

```powershell
python microservices/scripts/full_stack.py compose exec -T audit-db psql -U dialycore_audit -d dialycore_audit -c "SELECT occurred_at, source_service, action, outcome, actor_name_snapshot FROM audit_event ORDER BY occurred_at DESC LIMIT 15"
```

## Clean up afterwards

```powershell
python -B microservices/scripts/final_demo_rbac.py --revoke --local-demo
```

This removes the receipted demonstration overrides, including those from `--demo-permissions`. Apply them again
before the next rehearsal. Sign out of each browser window. Records created during a live run stay in the
deployment, so use a new hospital number each time.
