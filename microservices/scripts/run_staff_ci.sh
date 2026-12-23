#!/usr/bin/env bash
set -euo pipefail

key_dir="$(mktemp -d)"
export STAFF_PRIVATE_KEY_FILE="$key_dir/private.pem"
export STAFF_PUBLIC_KEY_FILE="$key_dir/public.pem"
export IDENTITY_DB_PASSWORD="$(openssl rand -hex 24)"
export DEMO_NURSE_PASSWORD="$(openssl rand -hex 24)"
export DEMO_PHYSICIAN_PASSWORD="$(openssl rand -hex 24)"
export DEMO_ADMIN_PASSWORD="$(openssl rand -hex 24)"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$STAFF_PRIVATE_KEY_FILE" 2>/dev/null
openssl pkey -in "$STAFF_PRIVATE_KEY_FILE" -pubout -out "$STAFF_PUBLIC_KEY_FILE"
# The parent directory is private on the host. The Docker image uses UID 10001.
chmod 0444 "$STAFF_PRIVATE_KEY_FILE" "$STAFF_PUBLIC_KEY_FILE"

compose=(docker compose -f microservices/compose.yml -f microservices/compose.staff.yml -p dialycore-staff)
cleanup() {
    local result=$?
    if ((result != 0)); then
        "${compose[@]}" logs --tail 100
    fi
    "${compose[@]}" down
    rm -f -- "$key_dir"/*
    rmdir -- "$key_dir"
}
trap cleanup EXIT

"${compose[@]}" up --build --wait --wait-timeout 240
python3 -B microservices/scripts/staff_demo.py
(
    cd frontend
    npm ci --no-audit --no-fund
    npm run typecheck
    npm run build -- --mode staff
    npm exec --yes --package=playwright@1.57.0 -- bash -c '
        playwright_dir="$(dirname "$(dirname "$(command -v playwright)")")/playwright"
        STAFF_BROWSER_PLAYWRIGHT="$playwright_dir/index.mjs" node scripts/staff-browser-check.mjs
    '
)

export ORDERS_DB_PASSWORD="$(openssl rand -hex 24)"
export ORDERS_COMPOSE_PROJECT=dialycore-staff
compose=(docker compose -f microservices/compose.yml -f microservices/compose.staff.yml
    -f microservices/compose.orders.yml -p "$ORDERS_COMPOSE_PROJECT")
"${compose[@]}" up --build --wait --wait-timeout 240
python3 -B microservices/scripts/orders_demo.py
python3 -B microservices/scripts/medications_demo.py

export SCHEDULING_DB_PASSWORD="$(openssl rand -hex 24)"
export WORKLOAD_PKI_DIR="$key_dir"
bash microservices/scripts/prepare_workload_ci.sh "$WORKLOAD_PKI_DIR"
compose+=( -f microservices/compose.scheduling.yml -f microservices/compose.workload.yml )
"${compose[@]}" up --build --wait --wait-timeout 240
python3 -B microservices/scripts/scheduling_demo.py
python3 -B microservices/scripts/patient_completion_demo.py
python3 -B microservices/scripts/vascular_access_demo.py
python3 -B microservices/scripts/session_events_check.py

export AUDIT_DB_PASSWORD="$(openssl rand -hex 24)"
export AUDIT_POLL_MS=200
python3 -B microservices/scripts/audit_check.py --enroll
compose+=( -f microservices/compose.audit.yml )
"${compose[@]}" up --build --wait --wait-timeout 240
python3 -B microservices/scripts/audit_check.py

export LAB_DB_PASSWORD="$(openssl rand -hex 24)"
compose+=( -f microservices/compose.laboratory.yml )
"${compose[@]}" up --build --wait --wait-timeout 240
python3 -B microservices/scripts/laboratory_check.py
python3 -B microservices/scripts/serology_check.py
python3 -B microservices/scripts/culture_check.py

compose+=( -f microservices/compose.reporting.yml )
"${compose[@]}" up --build --wait --wait-timeout 240
"${compose[@]}" exec -T reporting-service curl -fsS http://127.0.0.1:8089/actuator/health
"${compose[@]}" exec -T reporting-service curl -fsS http://discovery-server:8761/eureka/apps/REPORTING-SERVICE >/dev/null
python3 -B microservices/scripts/reporting_patient_check.py
python3 -B microservices/scripts/reporting_monthly_check.py
