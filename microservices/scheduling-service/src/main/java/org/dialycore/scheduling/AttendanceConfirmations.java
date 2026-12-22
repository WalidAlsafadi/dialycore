package org.dialycore.scheduling;

import java.util.UUID;
import org.dialycore.security.AttendanceEvent;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AttendanceConfirmations {
    private final JdbcClient db;
    private final SchedulingWrites writes;

    AttendanceConfirmations(JdbcClient db, SchedulingWrites writes) {
        this.db = db;
        this.writes = writes;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    AttendanceEvent.Result apply(AttendanceEvent event, String workload) {
        writes.lockPlanning();
        var prior = db.sql("SELECT * FROM treatment_attendance_receipt WHERE event_id = :id")
                .param("id", event.eventId()).query(Receipt.class).optional().orElse(null);
        if (prior != null) {
            if (!prior.matches(event, workload)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance event ID already has a different receipt");
            }
            return new AttendanceEvent.Result(event.eventId(), AttendanceEvent.Outcome.valueOf(prior.outcome()), prior.reason());
        }
        var occurrence = db.sql("SELECT patient_id, status FROM schedule_occurrence WHERE occurrence_id = :id")
                .param("id", event.occurrenceId()).query(Appointment.class).optional().orElse(null);
        String reason = conflict(event, occurrence);
        var outcome = reason == null ? AttendanceEvent.Outcome.CONFIRMED : AttendanceEvent.Outcome.CONFLICT;
        if (outcome == AttendanceEvent.Outcome.CONFIRMED) {
            db.sql("""
                    UPDATE schedule_occurrence SET status = 'ATTENDED', updated_at = CURRENT_TIMESTAMP
                    WHERE occurrence_id = :id AND status = 'SCHEDULED'
                    """).param("id", event.occurrenceId()).update();
        }
        db.sql("""
                INSERT INTO treatment_attendance_receipt
                    (event_id, occurrence_id, patient_id, treatment_session_id, nurse_id, workload, outcome, reason)
                VALUES (:event, :occurrence, :patient, :session, :nurse, :workload, :outcome, :reason)
                """).param("event", event.eventId()).param("occurrence", event.occurrenceId())
                .param("patient", event.patientId()).param("session", event.treatmentSessionId())
                .param("nurse", event.nurseId()).param("workload", workload).param("outcome", outcome.name())
                .param("reason", reason, java.sql.Types.VARCHAR).update();
        writes.auditAttendance(event, workload, outcome, reason);
        return new AttendanceEvent.Result(event.eventId(), outcome, reason);
    }

    private String conflict(AttendanceEvent event, Appointment appointment) {
        if (appointment == null) return "OCCURRENCE_NOT_FOUND";
        if (!appointment.patientId().equals(event.patientId())) return "PATIENT_MISMATCH";
        boolean confirmed = db.sql("""
                SELECT EXISTS (SELECT 1 FROM treatment_attendance_receipt WHERE outcome = 'CONFIRMED'
                    AND (occurrence_id = :occurrence OR treatment_session_id = :session))
                """).param("occurrence", event.occurrenceId()).param("session", event.treatmentSessionId())
                .query(Boolean.class).single();
        if (confirmed) return "ATTENDANCE_ALREADY_CONFIRMED";
        return "SCHEDULED".equals(appointment.status()) ? null : "OCCURRENCE_" + appointment.status();
    }

    record Appointment(UUID patientId, String status) {}
    record Receipt(UUID occurrenceId, UUID patientId, UUID treatmentSessionId, UUID nurseId, String workload,
                   String outcome, String reason) {
        boolean matches(AttendanceEvent event, String service) {
            return occurrenceId.equals(event.occurrenceId()) && patientId.equals(event.patientId())
                    && treatmentSessionId.equals(event.treatmentSessionId()) && nurseId.equals(event.nurseId())
                    && workload.equals(service);
        }
    }
}
