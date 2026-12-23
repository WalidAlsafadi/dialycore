# Deployment

The single supported target is a local Docker engine. The commands, prerequisites, private configuration, health
checks, backup, restore, upgrade and rotation procedures are in the
[unified deployment guide](../microservices/FULL_STACK.md). The [public demo](deployment/public-demo.md) hosts the
legacy application only.

## Quick reference

| Task | Command from the repository root |
|---|---|
| First start | `python microservices/scripts/full_stack.py start --initialize --demo-permissions` |
| Start again | `python microservices/scripts/full_stack.py start --no-build` |
| Start after code changes | `python microservices/scripts/full_stack.py start` |
| Stop, keeping data | `python microservices/scripts/full_stack.py stop` |
| Status | `python microservices/scripts/full_stack.py compose ps` |

Never run `docker compose down -v`, `docker volume prune` or `docker system prune --volumes` against a deployment
you want to keep.

## A second, isolated stack

Set `DIALYCORE_PROJECT` and `DIALYCORE_FRONTEND_PORT` to other values and pass a different `--config-dir`. The
containers, volumes and frontend image are then separate from the default project. It needs about 4 GB more Docker
memory.
