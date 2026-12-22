package org.dialycore.treatment;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.dialycore.security.TreatmentAuditEvent;
import org.dialycore.security.TreatmentWorkload;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class AuditOutbox {
    static final int MAX_ATTEMPTS = 8;
    private final JdbcClient db;

    AuditOutbox(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    Optional<Attempt> claim() {
        db.sql("""
                UPDATE treatment_audit_outbox SET failed_at = CURRENT_TIMESTAMP, last_error = 'RETRY_LIMIT',
                    lease_until = NULL, lease_id = NULL
                WHERE published_at IS NULL AND failed_at IS NULL AND attempts >= :max
                    AND lease_until <= CURRENT_TIMESTAMP
                """).param("max", MAX_ATTEMPTS).update();
        return db.sql("""
                WITH candidate AS (
                    SELECT event_id FROM treatment_audit_outbox
                    WHERE published_at IS NULL AND failed_at IS NULL AND attempts < :max
                        AND next_attempt_at <= CURRENT_TIMESTAMP
                        AND (lease_until IS NULL OR lease_until <= CURRENT_TIMESTAMP)
                    ORDER BY next_attempt_at, occurred_at, event_id LIMIT 1 FOR UPDATE SKIP LOCKED
                ), leased AS (
                    UPDATE treatment_audit_outbox a SET attempts = attempts + 1, lease_id = :lease,
                        lease_until = CURRENT_TIMESTAMP + INTERVAL '45 seconds'
                    FROM candidate WHERE a.event_id = candidate.event_id RETURNING a.*
                )
                SELECT a.*, coalesce(a.vascular_patient_id, s.patient_id) AS patient_id
                FROM leased a LEFT JOIN dialysis_sessions s ON a.session_id = s.session_id
                """).param("max", MAX_ATTEMPTS).param("lease", UUID.randomUUID()).query((row, index) -> new Attempt(
                        row.getObject("event_id", UUID.class), row.getObject("lease_id", UUID.class), row.getInt("attempts"),
                        row.getString("action"), row.getObject("actor_id", UUID.class), row.getObject("patient_id", UUID.class),
                        row.getObject("request_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class),
                        row.getObject("session_id", UUID.class), row.getObject("revision", Integer.class),
                        row.getObject("vascular_access_id", UUID.class), row.getObject("session_complication_id", UUID.class),
                        row.getObject("session_intervention_id", UUID.class))).optional();
    }

    void published(Attempt attempt) {
        db.sql("""
                UPDATE treatment_audit_outbox SET published_at = CURRENT_TIMESTAMP,
                    lease_until = NULL, lease_id = NULL, last_error = NULL
                WHERE event_id = :event AND lease_id = :lease AND published_at IS NULL AND failed_at IS NULL
                """).param("event", attempt.eventId()).param("lease", attempt.leaseId()).update();
    }

    void failed(Attempt attempt, String reason, boolean permanent) {
        boolean terminal = permanent || attempt.attempts() >= MAX_ATTEMPTS;
        db.sql("""
                UPDATE treatment_audit_outbox SET last_error = :reason, lease_until = NULL, lease_id = NULL,
                    failed_at = CASE WHEN :terminal THEN CURRENT_TIMESTAMP ELSE NULL END,
                    next_attempt_at = CURRENT_TIMESTAMP + make_interval(secs => :seconds)
                WHERE event_id = :event AND lease_id = :lease AND published_at IS NULL AND failed_at IS NULL
                """).param("event", attempt.eventId()).param("lease", attempt.leaseId()).param("terminal", terminal)
                .param("reason", terminal && !permanent ? "RETRY_LIMIT" : reason, Types.VARCHAR)
                .param("seconds", Math.min(60, 1 << attempt.attempts())).update();
    }

    record Attempt(UUID eventId, UUID leaseId, int attempts, String action, UUID actorId, UUID patientId,
                   UUID requestId, OffsetDateTime occurredAt, UUID sessionId, Integer revision,
                   UUID accessId, UUID complicationId, UUID interventionId) {
        TreatmentAuditEvent event() {
            var kind = TreatmentAuditEvent.Action.valueOf(action);
            UUID entity = switch (kind.entityType()) {
                case "TREATMENT_SHEET" -> sessionId;
                case "VASCULAR_ACCESS" -> accessId;
                case "SESSION_COMPLICATION" -> complicationId;
                case "SESSION_INTERVENTION" -> interventionId;
                default -> throw new IllegalArgumentException("Unsupported Treatment audit entity");
            };
            return new TreatmentAuditEvent(eventId, TreatmentWorkload.SUBJECT, kind, actorId, patientId,
                    entity, requestId, occurredAt, sessionId, revision);
        }
    }
}
