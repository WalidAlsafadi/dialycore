# Legacy FastAPI application and public demo

This is the earlier single-service version of DialyCore (React, FastAPI, SQLite). It serves the read-only public
demo at https://dialycore.vercel.app and remains a separate baseline. The academic submission is the microservices system
described in the [root README](../README.md). Run the commands below from the repository root.

The generator creates entirely fictional data. It does not anonymize, transform or sample real records.

## Quick start

### Prerequisites

- Python 3.11 or newer
- Node.js 20 or newer and npm
- Optional: Docker with Compose

### Backend

From the repository root on PowerShell:

```powershell
cd backend
py -m venv .venv
.venv\Scripts\Activate.ps1
python -m pip install -e ".[dev]"
Copy-Item .env.example .env
python generate_demo_data.py --patients 300 --seed 2026
uvicorn app.main:app --reload
```

On macOS/Linux, activate with `source .venv/bin/activate` and copy the environment example with `cp .env.example .env`.

The API is available at `http://localhost:8000`; interactive documentation is at `http://localhost:8000/docs`.

### Frontend

In another terminal:

```powershell
cd frontend
npm ci
Copy-Item .env.example .env.local
npm run dev
```

Open `http://localhost:3000`.

### Docker

```powershell
docker compose -f infra/docker/docker-compose.yml up --build
```

Compose generates the demo database on its named volume the first time it starts.

## Explore the demo

The Login page provides **Explore the Demo** with no username or password. It creates a read-only guest session so visitors can browse dashboards, patients, schedules, sessions, and clinical history without changing data. Set `ENABLE_DEMO_GUEST=false` to disable passwordless access.

For local testing, the generator also creates three staff accounts. All use the local-only password `DialyCoreDemo!2026`.

| Role | Email |
| --- | --- |
| Administrator | `admin@demo.dialycore.local` |
| Doctor | `doctor@demo.dialycore.local` |
| Nurse | `nurse@demo.dialycore.local` |

These credentials are intentionally obvious demonstration fixtures. Never reuse them for an internet-facing deployment.

For an internet-facing synthetic demonstration, enable `PUBLIC_DEMO_MODE=true`.
That server-side mode disables staff password login, administrator access, and
all mutations while retaining the read-only guest flow.

## Synthetic demo dataset

```powershell
cd backend
python generate_demo_data.py --patients 300 --seed 2026
```

The command safely recreates only `backend/dialycore_demo.db`. The default anchor date is `2026-09-01`, so a given seed produces repeatable records; pass `--anchor-date YYYY-MM-DD` to choose another deterministic reference date.

The generator independently authors patients, schedules, sessions, observations, doctor orders, medications, administrations, signatures, labs, analyses, cultures, dry-weight histories, serology, anticoagulation, access histories, users, and audit events. Values are software demonstration fixtures, not a clinical simulation or decision-support dataset.

## Roles and current limits

- Administrator: application access plus user-administration APIs
- Doctor: clinical workflows and unit statistics
- Nurse: patient, schedule, and dialysis-session workflows; unit statistics are hidden
- Guest visitor: passwordless read-only access to demonstration records

This is a demonstration authorization model. Frontend visibility is not a security boundary, and fine-grained staff permissions remain deployment work. See the documented [role model](requirements/roles-permissions.md).

## Quality checks

Run the complete local verification from the repository root:

```powershell
npm run check
```

This runs backend tests, the TypeScript check, the production frontend build, and the public-release candidate scanner.

## Security and deployment

- Configure a long random `JWT_SECRET`; startup fails without one when `APP_ENV=production`.
- Restrict `CORS_ORIGINS` to exact trusted frontend origins.
- Replace demo accounts and disable guest access unless the deployment contains synthetic public-demo data only.
- Add reviewed migrations, production persistence, backups, monitoring, audit retention, and disaster recovery.
- Complete local clinical, privacy, security, regulatory, and accessibility reviews.

For the constrained public synthetic demo, see
[Public demo deployment](deployment/public-demo.md). Vercel serves the
frontend while Render runs the read-only API and rebuilds the fictional SQLite
dataset on every start. This profile is intentionally separate from the
requirements of a real clinical deployment.

DialyCore is not a certified medical device, is not medical advice, and makes no compliance or production-readiness claim.
