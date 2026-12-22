package org.dialycore.treatment;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.dialycore.security.AttendanceEvent;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
class AttendanceDeliveries {
    private static final int MAX_ATTEMPTS = 8;
    private final JdbcClient db;

    AttendanceDeliveries(JdbcClient db) {
        this.db = db;
    }

    void enqueue(TreatmentSheet sheet, UUID nurse) {
        db.sql("""
                INSERT INTO treatment_attendance_delivery (event_id, occurrence_id, patient_id, treatment_session_id, nurse_id)
                VALUES (:event, :occurrence, :patient, :session, :nurse)
                """).param("event", UUID.randomUUID()).param("occurrence", sheet.scheduleOccurrenceId())
                .param("patient", sheet.patientId()).param("session", sheet.sessionId()).param("nurse", nurse).update();
    }

    AttendanceEvent event(UUID event) {
        return db.sql("SELECT * FROM treatment_attendance_delivery WHERE event_id = :id")
                .param("id", event).query(AttendanceEvent.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Committed attendance event not found"));
    }

    Optional<DeliveryStatus> status(UUID session) {
        return db.sql("""
                SELECT event_id, status, reason, attempts, updated_at FROM treatment_attendance_delivery
                WHERE treatment_session_id = :session
                """).param("session", session).query(DeliveryStatus.class).optional();
    }

    @Transactional
    Optional<Attempt> claim() {
        db.sql("""
                UPDATE treatment_attendance_delivery SET status = 'FAILED', reason = 'RETRY_LIMIT',
                    lease_until = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE status = 'PENDING' AND attempts >= :max AND lease_until <= CURRENT_TIMESTAMP
                """).param("max", MAX_ATTEMPTS).update();
        return db.sql("""
                WITH candidate AS (
                    SELECT event_id FROM treatment_attendance_delivery
                    WHERE status = 'PENDING' AND attempts < :max AND next_attempt_at <= CURRENT_TIMESTAMP
                        AND (lease_until IS NULL OR lease_until <= CURRENT_TIMESTAMP)
                    ORDER BY next_attempt_at, event_id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE treatment_attendance_delivery d SET attempts = attempts + 1,
                    lease_until = CURRENT_TIMESTAMP + INTERVAL '45 seconds', updated_at = CURRENT_TIMESTAMP
                FROM candidate WHERE d.event_id = candidate.event_id RETURNING d.*
                """).param("max", MAX_ATTEMPTS).query((row, index) -> new Attempt(
                        new AttendanceEvent(row.getObject("event_id", UUID.class), row.getObject("occurrence_id", UUID.class),
                                row.getObject("patient_id", UUID.class), row.getObject("treatment_session_id", UUID.class),
                                row.getObject("nurse_id", UUID.class)), row.getInt("attempts"))).optional();
    }

    void finish(Attempt attempt, String status, String reason) {
        db.sql("""
                UPDATE treatment_attendance_delivery SET status = :status, reason = :reason, lease_until = NULL,
                    updated_at = CURRENT_TIMESTAMP WHERE event_id = :event AND attempts = :attempt AND status = 'PENDING'
                """).param("event", attempt.event().eventId()).param("attempt", attempt.attempts())
                .param("status", status).param("reason", reason, java.sql.Types.VARCHAR).update();
    }

    void retry(Attempt attempt) {
        if (attempt.attempts() >= MAX_ATTEMPTS) {
            finish(attempt, "FAILED", "RETRY_LIMIT");
            return;
        }
        db.sql("""
                UPDATE treatment_attendance_delivery SET reason = 'DELIVERY_UNAVAILABLE', lease_until = NULL,
                    next_attempt_at = CURRENT_TIMESTAMP + make_interval(secs => :seconds),
                    updated_at = CURRENT_TIMESTAMP
                WHERE event_id = :event AND attempts = :attempt AND status = 'PENDING'
                """).param("event", attempt.event().eventId()).param("attempt", attempt.attempts())
                .param("seconds", Math.min(60, 1 << attempt.attempts())).update();
    }

    record Attempt(AttendanceEvent event, int attempts) {}
    record DeliveryStatus(UUID eventId, String status, String reason, int attempts, OffsetDateTime updatedAt) {}
}
