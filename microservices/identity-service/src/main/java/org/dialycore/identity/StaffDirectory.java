package org.dialycore.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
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
    private static final String MEMBER_COLUMNS =
            "staff_id, username, display_name, active, job_title, department, password_change_required";

    private final JdbcClient db;
    private final IdentityRepository repository;
    private final StaffSessions sessions;
    private final Clock clock;
    private final PasswordEncoder passwords;

    StaffDirectory(JdbcClient db, IdentityRepository repository, StaffSessions sessions, Clock clock,
                   PasswordEncoder passwords) {
        this.passwords = passwords;
        this.db = db;
        this.repository = repository;
        this.sessions = sessions;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<Member> staff(Jwt access) {
        administrator(access);
        return db.sql("SELECT " + MEMBER_COLUMNS + " FROM staff_accounts ORDER BY display_name, username")
                .query((row, index) -> member(row)).list();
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
                WHERE o.action <> 'LOGIN'
                ORDER BY o.occurred_at DESC, o.event_id LIMIT 100
                """).query((row, index) -> new Change(row.getObject("occurred_at", OffsetDateTime.class),
                        row.getString("actor_label"), row.getString("action"), row.getString("username"),
                        row.getString("detail"), row.getString("reason"))).list();
    }

    @Transactional(readOnly = true)
    List<Role> roleCatalog(Jwt access) {
        administrator(access);
        return db.sql("SELECT role_code FROM staff_roles ORDER BY role_code").query(String.class).list().stream()
                .map(role -> new Role(role, db.sql(
                                "SELECT permission_code FROM role_permissions WHERE role_code = :role ORDER BY 1")
                        .param("role", role).query(String.class).list()))
                .toList();
    }

    /** Sign-ins, password changes and administrative changes that concern one account. */
    @Transactional(readOnly = true)
    List<SecurityEvent> securityEvents(Jwt access, UUID target) {
        administrator(access);
        find(target);
        return db.sql("""
                SELECT occurred_at, action, outcome, actor_label, detail, reason FROM identity_audit_outbox
                WHERE entity_id = :staff OR actor_id = :staff AND action <> 'REFRESH' AND action NOT LIKE 'STAFF\\_%'
                ORDER BY occurred_at DESC, event_id LIMIT 100
                """).param("staff", target).query((row, index) -> new SecurityEvent(
                        row.getObject("occurred_at", OffsetDateTime.class), row.getString("action"),
                        row.getString("outcome"), row.getString("actor_label"), row.getString("detail"),
                        row.getString("reason"))).list();
    }

    /** Creates an account with a generated temporary credential that is returned once and never stored in clear. */
    @Transactional
    Credential create(Jwt access, NewAccount input, String reason) {
        var actor = administrator(access);
        String username = input.username().strip().toLowerCase(Locale.ROOT);
        var roles = knownRoles(input.roles());
        UUID staff = UUID.randomUUID();
        String temporary = PasswordRules.temporary();
        int inserted = db.sql("""
                INSERT INTO staff_accounts
                    (staff_id, username, password_hash, display_name, job_title, department, password_change_required)
                VALUES (:staff, :username, :hash, :name, :title, :department, TRUE)
                ON CONFLICT (username) DO NOTHING
                """).param("staff", staff).param("username", username).param("hash", passwords.encode(temporary))
                .param("name", input.displayName().strip()).param("title", blankToNull(input.jobTitle()), Types.VARCHAR)
                .param("department", blankToNull(input.department()), Types.VARCHAR).update();
        if (inserted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is already in use");
        }
        assign(staff, roles);
        record(actor, "STAFF_CREATED", staff, String.join(",", roles), reason);
        return new Credential(find(staff), temporary);
    }

    /** Changes roles, job title and department. Permissions follow on the account's next request. */
    @Transactional
    Member setRoles(Jwt access, UUID target, List<String> requested, String jobTitle, String department,
                    String reason) {
        var actor = administratorOfSomeoneElse(access, target);
        lock(target);
        var roles = knownRoles(requested);
        db.sql("UPDATE staff_accounts SET job_title = :title, department = :department WHERE staff_id = :staff")
                .param("title", blankToNull(jobTitle), Types.VARCHAR)
                .param("department", blankToNull(department), Types.VARCHAR).param("staff", target).update();
        db.sql("DELETE FROM staff_account_roles WHERE staff_id = :staff").param("staff", target).update();
        assign(target, roles);
        record(actor, "STAFF_ROLES_SET", target, String.join(",", roles), reason);
        return find(target);
    }

    @Transactional
    Credential resetPassword(Jwt access, UUID target, String reason) {
        var actor = administratorOfSomeoneElse(access, target);
        lock(target);
        String temporary = PasswordRules.temporary();
        repository.setPassword(target, passwords.encode(temporary), true, now());
        repository.revokeAll(target, now());
        record(actor, "STAFF_PASSWORD_RESET", target, null, reason);
        return new Credential(find(target), temporary);
    }

    private List<String> knownRoles(List<String> requested) {
        var known = db.sql("SELECT role_code FROM staff_roles").query(String.class).list();
        var roles = requested.stream().distinct().sorted().toList();
        if (!known.containsAll(roles)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Unknown role");
        }
        return roles;
    }

    private void assign(UUID staff, List<String> roles) {
        for (var role : roles) {
            db.sql("INSERT INTO staff_account_roles (staff_id, role_code) VALUES (:staff, :role)")
                    .param("staff", staff).param("role", role).update();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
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
        return db.sql("SELECT " + MEMBER_COLUMNS + " FROM staff_accounts WHERE staff_id = :staff")
                .param("staff", target).query((row, index) -> member(row)).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff account not found"));
    }

    private Member member(ResultSet row) throws SQLException {
        UUID staff = row.getObject("staff_id", UUID.class);
        var overrides = db.sql("""
                SELECT permission_code, allowed FROM staff_permission_overrides
                WHERE staff_id = :staff ORDER BY permission_code
                """).param("staff", staff).query((override, index) -> new Override(override.getString("permission_code"),
                        override.getBoolean("allowed") ? Effect.ALLOW : Effect.DENY)).list();
        return new Member(staff, row.getString("username"), row.getString("display_name"), row.getBoolean("active"),
                repository.roles(staff), repository.permissions(staff), overrides, row.getString("job_title"),
                row.getString("department"), row.getBoolean("password_change_required"));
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
                  List<String> permissions, List<Override> overrides, String jobTitle, String department,
                  boolean passwordChangeRequired) {}
    record NewAccount(String username, String displayName, String jobTitle, String department, List<String> roles) {}
    record Credential(Member account, String temporaryPassword) {}
    record Role(String role, List<String> permissions) {}
    record SecurityEvent(OffsetDateTime occurredAt, String action, String outcome, String actorName, String detail,
                         String reason) {}
    record Change(OffsetDateTime occurredAt, String actorName, String action, String username, String detail,
                  String reason) {}
}
