# Security design

Reporting a vulnerability and the rules for data are in the [security policy](../SECURITY.md).

## Controls in place

- Passwords are stored as BCrypt hashes (strength 12). Sign-in compares against a dummy hash for unknown accounts.
- Access tokens are RS256, five minutes, with issuer and audience checks. Refresh tokens are random, rotate on every
  use and are stored only as SHA-256 digests. A device session lasts at most eight hours and can be revoked.
- Each service validates the token and then re-reads the caller's live roles and permissions from Identity. If
  Identity cannot answer, the request fails with `503`.
- Permissions are deny by default. A per-account deny wins over a role grant. The administrator role holds only
  `identity.staff.manage`. Signing, acknowledgment and prescribing also require the matching role.
- Service-to-service writes use mutual TLS and certificate-bound, purpose-limited workload tokens.
- Only Nginx is published, on `127.0.0.1`. It sends a Content-Security-Policy and omits query strings from logs.
- Secrets are generated per deployment into a private directory outside the repository.
- Demonstration tooling refuses to write unless the deployment is positively marked synthetic.

## Known limitations

- No TLS between browser and Nginx or between services other than the mutual TLS paths. Do not expose beyond
  loopback.
- No login rate limiting, lockout, MFA or idle sign-out.
- Patient-specific access control is not implemented: a permission applies to all patients.
- No staff administration or password change. Accounts are seeded demonstration accounts.
- Central audit covers Treatment changes and Reporting reads only, and there is no audit search API.
- Anyone with access to the local Docker engine can read container configuration, including passwords.
- Backups, key rotation and certificate renewal are manual. Local certificates expire after 365 days.
