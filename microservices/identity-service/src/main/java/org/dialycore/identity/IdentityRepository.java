package org.dialycore.identity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class IdentityRepository {
    private final JdbcClient db;

    IdentityRepository(JdbcClient db) {
        this.db = db;
    }

    Optional<Account> accountByUsername(String username) {
        return db.sql("""
                SELECT staff_id, password_hash, display_name, active FROM staff_accounts WHERE username = :username
                """).param("username", username).query((row, index) -> new Account(
                row.getObject("staff_id", UUID.class), row.getString("password_hash"),
                row.getString("display_name"), row.getBoolean("active"))).optional();
    }

    Optional<String> liveDisplayName(UUID staffId, UUID sessionId, OffsetDateTime now) {
        return db.sql("""
                SELECT a.display_name FROM staff_accounts a JOIN device_sessions s USING (staff_id)
                WHERE a.staff_id = :staff AND s.session_id = :session AND a.active
                  AND s.revoked_at IS NULL AND s.expires_at > :now
                """).param("staff", staffId).param("session", sessionId).param("now", now)
                .query(String.class).optional();
    }

    String username(UUID staffId) {
        return db.sql("SELECT username FROM staff_accounts WHERE staff_id = :staff")
                .param("staff", staffId).query(String.class).single();
    }

    boolean passwordChangeRequired(UUID staffId) {
        return db.sql("SELECT password_change_required FROM staff_accounts WHERE staff_id = :staff")
                .param("staff", staffId).query(Boolean.class).optional().orElse(false);
    }

    void setPassword(UUID staffId, String passwordHash, boolean changeRequired, OffsetDateTime now) {
        db.sql("""
                UPDATE staff_accounts SET password_hash = :hash, password_change_required = :required,
                    password_changed_at = :now WHERE staff_id = :staff
                """).param("hash", passwordHash).param("required", changeRequired).param("now", now)
                .param("staff", staffId).update();
    }

    void revokeAll(UUID staffId, OffsetDateTime now) {
        db.sql("UPDATE device_sessions SET revoked_at = :now WHERE staff_id = :staff AND revoked_at IS NULL")
                .param("now", now).param("staff", staffId).update();
    }

    List<StaffName> names(List<UUID> staffIds) {
        return db.sql("SELECT staff_id, display_name, job_title FROM staff_accounts WHERE staff_id IN (:ids)")
                .param("ids", staffIds).query((row, index) -> new StaffName(row.getObject("staff_id", UUID.class),
                        row.getString("display_name"), row.getString("job_title"))).list();
    }

    List<String> permissions(UUID staffId) {
        return db.sql("""
                SELECT DISTINCT p.permission_code
                FROM permissions p
                LEFT JOIN staff_permission_overrides o ON o.permission_code = p.permission_code AND o.staff_id = :staff
                WHERE COALESCE(o.allowed, EXISTS (
                    SELECT 1 FROM staff_account_roles a JOIN role_permissions rp USING (role_code)
                    WHERE a.staff_id = :staff AND rp.permission_code = p.permission_code
                ))
                ORDER BY p.permission_code
                """).param("staff", staffId).query(String.class).list();
    }

    List<String> roles(UUID staffId) {
        return db.sql("SELECT role_code FROM staff_account_roles WHERE staff_id = :staff ORDER BY role_code")
                .param("staff", staffId).query(String.class).list();
    }

    void createSession(UUID session, UUID staffId, String device, String digest, OffsetDateTime now,
                       OffsetDateTime expires) {
        db.sql("""
                INSERT INTO device_sessions (session_id, staff_id, device_label, refresh_digest, created_at, expires_at)
                VALUES (:session, :staff, :device, :digest, :now, :expires)
                """).param("session", session).param("staff", staffId).param("device", device)
                .param("digest", digest).param("now", now).param("expires", expires).update();
    }

    Optional<Rotation> rotate(String digest, String replacement, OffsetDateTime now) {
        return db.sql("""
                UPDATE device_sessions s SET refresh_digest = :replacement
                FROM staff_accounts a
                WHERE s.staff_id = a.staff_id AND a.active AND s.refresh_digest = :digest
                   AND s.revoked_at IS NULL AND s.expires_at > :now
                RETURNING s.session_id, s.staff_id, a.display_name
                """).param("digest", digest).param("replacement", replacement).param("now", now)
                .query((row, index) -> new Rotation(row.getObject("session_id", UUID.class),
                        row.getObject("staff_id", UUID.class), row.getString("display_name"))).optional();
    }

    List<Device> devices(UUID staffId) {
        return db.sql("""
                SELECT session_id, device_label, created_at, expires_at, revoked_at
                FROM device_sessions WHERE staff_id = :staff ORDER BY created_at DESC, session_id
                LIMIT 100
                """).param("staff", staffId).query((row, index) -> new Device(row.getObject("session_id", UUID.class),
                row.getString("device_label"), row.getObject("created_at", OffsetDateTime.class),
                row.getObject("expires_at", OffsetDateTime.class), row.getObject("revoked_at", OffsetDateTime.class)))
                .list();
    }

    boolean revoke(UUID staffId, UUID target, OffsetDateTime now) {
        return db.sql("""
                UPDATE device_sessions SET revoked_at = COALESCE(revoked_at, :now)
                WHERE staff_id = :staff AND session_id = :session
                """).param("now", now).param("staff", staffId).param("session", target).update() == 1;
    }

    void audit(String action, String outcome, UUID actor, String label, UUID session, OffsetDateTime now) {
        db.sql("""
                INSERT INTO identity_audit_outbox
                    (event_id, actor_id, actor_label, action, outcome, entity_id, request_id, occurred_at)
                VALUES (:event, :actor, :label, :action, :outcome, :session, :request, :now)
                """).param("event", UUID.randomUUID()).param("actor", actor, Types.OTHER)
                .param("label", label, Types.VARCHAR).param("action", action).param("outcome", outcome)
                .param("session", session, Types.OTHER).param("request", UUID.randomUUID()).param("now", now).update();
    }

    void seed(String username, String passwordHash, String displayName, String role) {
        db.sql("""
                WITH inserted AS (
                    INSERT INTO staff_accounts (staff_id, username, password_hash, display_name)
                    VALUES (:id, :username, :hash, :label)
                    ON CONFLICT (username) DO NOTHING RETURNING staff_id
                )
                INSERT INTO staff_account_roles (staff_id, role_code) SELECT staff_id, :role FROM inserted
                """).param("id", UUID.randomUUID()).param("username", username).param("hash", passwordHash)
                .param("label", displayName).param("role", role).update();
    }

    record StaffName(UUID staffId, String displayName, String jobTitle) {}
    record Account(UUID staffId, String passwordHash, String displayName, boolean active) {}
    record Rotation(UUID sessionId, UUID staffId, String displayName) {}
    record Device(UUID sessionId, String deviceLabel, OffsetDateTime createdAt,
                  OffsetDateTime expiresAt, OffsetDateTime revokedAt) {}
}
