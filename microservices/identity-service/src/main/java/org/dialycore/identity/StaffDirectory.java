package org.dialycore.identity;

import java.sql.Types;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Staff and permission administration. Every call re-reads the caller's live permissions, and nobody can change
 * their own account, so holding identity.staff.manage does not let a person give themselves clinical access.
 */
@Service
class StaffDirectory {
    static final String MANAGE = "identity.staff.manage";

    private final JdbcClient db;
    private final IdentityRepository repository;
    private final StaffSessions sessions;
    private final Clock clock;

    StaffDirectory(JdbcClient db, IdentityRepository repository, StaffSessions sessions, Clock clock) {
        this.db = db;
        this.repository = repository;
        this.sessions = sessions;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<Member> staff(Jwt access) {
        administrator(access);
        return db.sql("SELECT staff_id, username, display_name, active FROM staff_accounts ORDER BY username")
                .query((row, index) -> member(row.getObject("staff_id", UUID.class), row.getString("username"),
                        row.getString("display_name"), row.getBoolean("active"))).list();
    }

    @Transactional(readOnly = true)
    List<String> permissionCodes(Jwt access) {
        administrator(access);
        return db.sql("SELECT permission_code FROM permissions ORDER BY permission_code").query(String.class).list();
    }

    @Transactional(readOnly = true)
    List<Change> changes(Jwt access) {
        administrator(access);
        return db.sql("""
                SELECT o.occurred_at, o.actor_label, o.action, o.detail, o.reason, a.username
                FROM identity_audit_outbox o JOIN staff_accounts a ON a.staff_id = o.entity_id
                ORDER BY o.occurred_at DESC, o.event_id LIMIT 100
                """).query((row, index) -> new Change(row.getObject("occurred_at", OffsetDateTime.class),
                        row.getString("actor_label"), row.getString("action"), row.getString("username"),
                        row.getString("detail"), row.getString("reason"))).list();
    }

    @Transactional
    Member setPermission(Jwt access, UUID target, String permission, Effect effect, String reason) {
        var actor = administratorOfSomeoneElse(access, target);
        lock(target);
        if (db.sql("SELECT 1 FROM permissions WHERE permission_code = :code").param("code", permission)
                .query(Integer.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Permission not found");
        }
        if (effect == Effect.DEFAULT) {
            db.sql("DELETE FROM staff_permission_overrides WHERE staff_id = :staff AND permission_code = :code")
                    .param("staff", target).param("code", permission).update();
        } else {
            db.sql("""
                    INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
                    VALUES (:staff, :code, :allowed)
                    ON CONFLICT (staff_id, permission_code) DO UPDATE SET allowed = EXCLUDED.allowed
                    """).param("staff", target).param("code", permission).param("allowed", effect == Effect.ALLOW).update();
        }
        // The administrator now owns this override, so demonstration tooling must no longer remove it.
        db.sql("""
                UPDATE demo_grant_receipt SET revoked_at = :now
                WHERE staff_id = :staff AND permission_code = :code AND revoked_at IS NULL
                """).param("now", now()).param("staff", target).param("code", permission).update();
        record(actor, "STAFF_PERMISSION_SET", target, permission + " " + effect, reason);
        return find(target);
    }

    @Transactional
    Member setActive(Jwt access, UUID target, boolean active, String reason) {
        var actor = administratorOfSomeoneElse(access, target);
        lock(target);
        db.sql("UPDATE staff_accounts SET active = :active WHERE staff_id = :staff")
                .param("active", active).param("staff", target).update();
        if (!active) {
            db.sql("UPDATE device_sessions SET revoked_at = :now WHERE staff_id = :staff AND revoked_at IS NULL")
                    .param("now", now()).param("staff", target).update();
        }
        record(actor, active ? "STAFF_ACTIVATED" : "STAFF_DEACTIVATED", target, null, reason);
        return find(target);
    }

    private StaffSessions.Profile administrator(Jwt access) {
        var profile = sessions.current(access);
        if (!profile.permissions().contains(MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Staff administration permission required");
        }
        return profile;
    }

    private StaffSessions.Profile administratorOfSomeoneElse(Jwt access, UUID target) {
        var profile = administrator(access);
        if (profile.staffId().equals(target)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot change your own account");
        }
        return profile;
    }

    private void lock(UUID target) {
        if (db.sql("SELECT 1 FROM staff_accounts WHERE staff_id = :staff FOR UPDATE").param("staff", target)
                .query(Integer.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff account not found");
        }
    }

    private Member find(UUID target) {
        return db.sql("SELECT username, display_name, active FROM staff_accounts WHERE staff_id = :staff")
                .param("staff", target).query((row, index) -> member(target, row.getString("username"),
                        row.getString("display_name"), row.getBoolean("active"))).single();
    }

    private Member member(UUID staff, String username, String name, boolean active) {
        var overrides = db.sql("""
                SELECT permission_code, allowed FROM staff_permission_overrides
                WHERE staff_id = :staff ORDER BY permission_code
                """).param("staff", staff).query((row, index) -> new Override(row.getString("permission_code"),
                        row.getBoolean("allowed") ? Effect.ALLOW : Effect.DENY)).list();
        return new Member(staff, username, name, active, repository.roles(staff), repository.permissions(staff), overrides);
    }

    private void record(StaffSessions.Profile actor, String action, UUID target, String detail, String reason) {
        db.sql("""
                INSERT INTO identity_audit_outbox
                    (event_id, actor_id, actor_label, action, outcome, entity_id, request_id, occurred_at, detail, reason)
                VALUES (:event, :actor, :label, :action, 'SUCCESS', :target, :request, :now, :detail, :reason)
                """).param("event", UUID.randomUUID()).param("actor", actor.staffId()).param("label", actor.displayName())
                .param("action", action).param("target", target).param("request", UUID.randomUUID()).param("now", now())
                .param("detail", detail, Types.VARCHAR).param("reason", reason).update();
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    enum Effect { ALLOW, DENY, DEFAULT }
    record Override(String permission, Effect effect) {}
    record Member(UUID staffId, String username, String displayName, boolean active, List<String> roles,
                  List<String> permissions, List<Override> overrides) {}
    record Change(OffsetDateTime occurredAt, String actorName, String action, String username, String detail,
                  String reason) {}
}
