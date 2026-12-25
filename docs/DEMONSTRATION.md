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
| Administrator sign-in | Only the **Staff** menu appears: no clinical workspace |
| Manage staff and permissions | Staff screen: choose Demo Physician, allow `audit.read` with a reason |
| Physician sign-in, find a patient | Patients page, search `DEMO-HOSP-942100` |
| Clinical records | Patient file, Clinical Record tab |
| Vascular access | Vascular access, on the clinical record |
| Treatment records | New treatment sheet as nurse, sign and lock |
| Appointments and schedules | Schedule |
| Medications and prescriptions | Prescriptions and Medications screens |
| Laboratory records | Laboratory screens, including a correction |
| Reports | Unit Stats, after the opt-in Reporting grants |
| Audit history | Physician signs in again; **Audit** screen, search `SHEET_SIGNED`; the search itself appears |

The Audit screen covers treatment changes and sensitive reads, reports and audit searches. Other services keep
their records locally. Staff changes are listed on the Staff screen.

## Clean up afterwards

```powershell
python -B microservices/scripts/final_demo_rbac.py --revoke --local-demo
```

This removes the receipted demonstration overrides, including those from `--demo-permissions`. Apply them again
before the next rehearsal. On the Staff screen, set `audit.read` back to **Follow the role**. Sign out of each browser window. Records created during a live run stay in the
deployment, so use a new hospital number each time.
