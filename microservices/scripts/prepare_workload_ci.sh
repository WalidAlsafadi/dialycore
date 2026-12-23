#!/usr/bin/env bash
set -euo pipefail

cd "${1:?Supply a private temporary directory}"
mode="${2:-ci}"
case "$mode" in
    ci) days=1; ca_name='DialyCore CI workload CA' ;;
    local) days=365; ca_name='DialyCore local workload CA' ;;
    *) echo 'Expected ci or local PKI mode' >&2; exit 2 ;;
esac
umask 077
# Git Bash must pass X.509 subjects such as /CN=... unchanged to Windows OpenSSL.
export MSYS2_ARG_CONV_EXCL='*'
openssl req -x509 -newkey rsa:2048 -nodes -days "$days" -subj "/CN=$ca_name" \
    -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign,cRLSign' \
    -addext 'subjectKeyIdentifier=hash' \
    -keyout workload-ca.key -out workload-ca.crt 2>/dev/null

issue() {
    local name="$1" usage="$2" hostname="${3:-$1}"
    openssl req -new -newkey rsa:2048 -nodes -subj "/CN=$name" \
        -keyout "$name.key" -out "$name.csr" 2>/dev/null
    printf 'subjectAltName=DNS:%s,DNS:localhost\nextendedKeyUsage=%s\nkeyUsage=critical,digitalSignature,keyEncipherment\nbasicConstraints=critical,CA:FALSE\nsubjectKeyIdentifier=hash\nauthorityKeyIdentifier=keyid:always\n' \
        "$hostname" "$usage" > "$name.ext"
    openssl x509 -req -in "$name.csr" -CA workload-ca.crt -CAkey workload-ca.key -CAcreateserial \
        -days "$days" -sha256 -out "$name.crt" \
        -extfile "$name.ext" \
        2>/dev/null
}

issue identity-service serverAuth
issue scheduling-service serverAuth
issue treatment-service clientAuth
issue treatment-attendance serverAuth treatment-service
issue scheduling-attendance clientAuth
if [[ "$mode" == ci ]]; then
    issue unregistered-workload clientAuth
fi
issue audit-service serverAuth
issue treatment-audit clientAuth
issue reporting-audit clientAuth
keytool -importcert -noprompt -alias workload-ca -file workload-ca.crt \
    -keystore workload-trust.p12 -storetype PKCS12 -storepass changeit >/dev/null 2>&1
# Compose binds the files read-only. The host directory stays private and the services run as UID 10001.
chmod 0444 identity-service.{crt,key} scheduling-service.{crt,key} treatment-service.{crt,key} workload-ca.crt workload-trust.p12
chmod 0444 treatment-attendance.{crt,key} scheduling-attendance.{crt,key}
chmod 0444 audit-service.{crt,key} treatment-audit.{crt,key}
chmod 0444 reporting-audit.{crt,key}
