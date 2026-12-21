# DialyCore project guidance

## Binding approved implementation contract

**Before implementation, read [`docs/APPROVED_IMPLEMENTATION_CONTRACT.md`](docs/APPROVED_IMPLEMENTATION_CONTRACT.md) in full.** It is the user's latest approved business/design baseline and supersedes older conflicting proposals (especially prescription status, medication variants, Scheduling reference ownership, missed-session behavior, and video timing). The professor's original assignment remains authoritative for required submission deliverables. Current source and tests, not design docs, establish implementation status. Preserve the P0 academic fallback, avoid invented clinical decisions, and verify/report each milestone.

## Scope and architecture

- Use the dedicated `phase-3-spring-microservices` branch for the academic milestone. Read [the submission specification](docs/SUBMISSION_SPEC.md) and [the progress log](docs/IMPLEMENTATION_PROGRESS.md) before changing scope or resuming work.
- Use the [extended implementation specification](docs/PHASE3_FULL_IMPLEMENTATION_SPEC.md) for Phase 3 expansion. Preserve the P0 fallback and verify the opt-in staff deployment separately.
- Keep Spring applications, database schemas, Compose configuration, and demonstration tooling in `microservices/`. Preserve the React/FastAPI application, its SQLite database, synthetic-data generator, existing Compose stack, and public demo as a separate baseline.
- Use the compatible Spring Boot and Spring Cloud versions pinned in the Maven reactor. Route client-facing Patient and Treatment APIs through Spring Cloud Gateway. Externalize configuration in Config Server and use Eureka for discovery.
- Give each business service its own PostgreSQL schema, credentials, and database. Treatment references a patient by UUID and verifies that reference through Patient Service REST. Prohibit cross-database foreign keys, direct reads from another service's store, and SQLite migration in this milestone.
- Preserve clinical history and the distinction between a planned and a performed session. Prohibit clinical hard deletion. Use only the approved lifecycle values and transitions when implementing patient status. Derive any future staff attribution from authenticated identity.

## Privacy and development

- Use synthetic records in development, tests, logs, and demos. Keep real identifiers, patient records, credentials, and database exports out of Git, fixtures, and published evidence.
- Bind the unauthenticated Spring demo to loopback and keep the databases and direct business-service ports on private Compose networks. Public clinical mutation APIs require authentication and authorization. Describe the demo as an academic implementation.
- Make focused, reversible changes. Diagnose and retry failures before handing off. Work autonomously on routine decisions, seek approval for genuinely risky or destructive actions, credentials, or unavoidable external requirements, and respect sandbox and access boundaries.
- Record meaningful milestones, exact verification results, blockers, and the next action in the progress log. Commit verified checkpoints on the implementation branch. Avoid destructive Git commands and volume removal.

## Verification

- Run `mvn -B -ntp -f microservices/pom.xml verify` for Spring changes.
- Run the dedicated Compose stack and `python microservices/scripts/demo.py` for changes to runtime behavior, contracts, or infrastructure. Verify the two databases and the REST lookup end to end.
- For staff workflow changes, run frontend typecheck and build, the staff REST/SQL demo, and its Chrome workflow through Gateway. The Phase 3 CI job runs these after the fallback demo.
- Check the legacy regression suite with disposable SQLite data when making a release checkpoint or touching shared behavior. Run `python scripts/public_release_check.py` before publication.
- Record what ran, where it ran, and its result. Distinguish local Docker Desktop, Linux Docker CI, and native runtime evidence.
