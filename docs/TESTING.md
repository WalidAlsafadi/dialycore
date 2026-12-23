# Testing

| Check | Command from the repository root | Needs |
|---|---|---|
| Java unit tests and build | `mvn -B -ntp -f microservices/pom.xml verify` | Java 21, Maven |
| Tooling unit tests | `python -B -m unittest discover -s microservices/scripts -p "test_*.py"` | Python |
| Frontend types and build | `npm --prefix frontend ci`, `run typecheck`, `run build` | Node 22 |
| Two-service fallback | `docker compose -f microservices/compose.yml up --build --wait`, then `python microservices/scripts/demo.py` | Docker |
| Staff workflows and security boundaries | `bash microservices/scripts/run_staff_ci.sh` | Linux, Docker, Node |
| Unified persistence | `full_stack_check.py` | disposable CI runner only |
| Seeding, grants, outages, idempotency | `integration_check.py`, see [isolated integration check](DEMO_DATA_AND_RBAC.md#isolated-integration-check) | Docker, about 4 GB free |
| Release candidate scan | `python scripts/public_release_check.py` | Python |
| Legacy application | `npm run check` | Python, Node |

GitHub Actions runs `.github/workflows/phase3.yml` (Spring, tooling, staff stack, unified stack and the isolated
integration check) and `.github/workflows/ci.yml` (legacy application and release scan).

The Java tests are unit tests with mocked collaborators. Database behaviour, migrations, transactions and
idempotency are exercised by the Compose-based scripts. There is no frontend unit test or lint configuration; the
staff workflows are covered by a browser script.
