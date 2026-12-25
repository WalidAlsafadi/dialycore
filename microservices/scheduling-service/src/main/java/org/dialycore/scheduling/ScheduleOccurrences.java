package org.dialycore.scheduling;

import static org.dialycore.scheduling.ScheduleModels.*;
import static org.dialycore.scheduling.SchedulingWrites.actorId;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ScheduleOccurrences {
    private final JdbcClient db;
    private final SchedulingWrites writes;
    private final ScheduleResources rooms;
    private final SchedulingPatients patients;

    ScheduleOccurrences(JdbcClient db, SchedulingWrites writes, ScheduleResources rooms, SchedulingPatients patients) {
        this.db = db;
        this.writes = writes;
        this.rooms = rooms;
        this.patients = patients;
    }

    Occurrence get(UUID id) {
        return db.sql("SELECT * FROM schedule_occurrence WHERE occurrence_id = :id").param("id", id)
                .query(Occurrence.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Occurrence not found"));
    }

    List<Occurrence> forPatient(UUID patientId, int limit, int offset) {
        return db.sql("""
                SELECT * FROM schedule_occurrence WHERE patient_id = :patient
                ORDER BY appointment_date, occurrence_id LIMIT :limit OFFSET :offset
                """).param("patient", patientId).param("limit", limit).param("offset", offset)
                .query(Occurrence.class).list();
    }

    /** One unit day, ordered as the room board shows it. A day holds at most the unit's combined capacity. */
    List<Occurrence> forDate(LocalDate date) {
        return db.sql("""
                SELECT * FROM schedule_occurrence WHERE appointment_date = :date
                ORDER BY period, room_id, occurrence_id LIMIT 500
                """).param("date", date).query(Occurrence.class).list();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    Occurrence book(OccurrenceInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("OCCURRENCE_BOOK", key, input, actor);
        if (!claim.created()) return get(claim.id());
        boolean recurring = input.slotId() != null;
        if (recurring) {
            if (input.patientId() != null || input.roomId() != null || input.period() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A recurring occurrence derives its booking from the slot");
            }
            var target = slot(input.slotId());
            patients.verify(target.patientId(), key, actor);
            writes.lockPlanning();
            target = slot(input.slotId());
            var date = input.appointmentDate();
            if (!slotApplies(target, date)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Slot does not apply on this date");
            }
            return insert(claim.id(), input.slotId(), target.patientId(), target.roomId(), date, target.period(), actor, key);
        }
        if (input.patientId() == null || input.roomId() == null || input.period() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ad hoc bookings require a patient, room, and period");
        }
        patients.verify(input.patientId(), key, actor);
        writes.lockPlanning();
        return insert(claim.id(), null, input.patientId(), input.roomId(), input.appointmentDate(),
                period(input.period()), actor, key);
    }

    static boolean slotApplies(SlotBooking slot, LocalDate date) {
        return !date.isBefore(slot.effectiveFrom()) && (slot.effectiveUntil() == null || date.isBefore(slot.effectiveUntil()))
                && date.getDayOfWeek().getValue() == slot.dayOfWeek();
    }

    private SlotBooking slot(UUID id) {
        return db.sql("""
                SELECT r.patient_id, s.room_id, s.period, s.day_of_week, r.effective_from, r.effective_until
                FROM schedule_slot s JOIN recurring_schedule r USING (schedule_id) WHERE s.slot_id = :id
                """).param("id", id).query(SlotBooking.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule slot not found"));
    }

    Occurrence insert(UUID id, UUID slotId, UUID patient, UUID room, LocalDate date, String period,
                      JwtAuthenticationToken actor, UUID correlation) {
        rooms.requireSpace(room, date, period);
        try {
            db.sql("""
                    INSERT INTO schedule_occurrence (occurrence_id, slot_id, patient_id, room_id, appointment_date, period)
                    VALUES (:id, :slot, :patient, :room, :date, :period)
                    """).param("id", id).param("slot", slotId, Types.OTHER).param("patient", patient)
                    .param("room", room).param("date", date).param("period", period).update();
        } catch (DuplicateKeyException exception) {
            throw conflict("This recurring slot already has an occurrence on that date");
        }
        writes.audit("OCCURRENCE_BOOKED", "SCHEDULE_OCCURRENCE", id, patient, actor, correlation);
        return get(id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    Occurrence outcome(UUID id, StatusInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("OCCURRENCE_STATUS", key, new OutcomeRequest(id, input), actor);
        if (!claim.created()) return get(id);
        writes.lockPlanning();
        var current = get(id);
        if (!"SCHEDULED".equals(current.status())) throw conflict("Only a scheduled occurrence can receive an outcome");
        if (input.status() == Outcome.CANCELLED) {
            requireReason(input.reason());
            recordException(UUID.randomUUID(), current, null, "CANCELLATION", input.reason(), actor, key);
        }
        changeStatus(current, input.status().name(), actor, key);
        return get(id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    ExceptionRecord reschedule(RescheduleInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("OCCURRENCE_RESCHEDULE", key, input, actor);
        if (!claim.created()) return exception(claim.id());
        var patient = get(input.occurrenceId()).patientId();
        patients.verify(patient, key, actor);
        writes.lockPlanning();
        var original = get(input.occurrenceId());
        if (!List.of("SCHEDULED", "MISSED").contains(original.status())) {
            throw conflict("Only a scheduled or missed occurrence can be explicitly rescheduled");
        }
        if (!exceptionsFor(original.occurrenceId()).isEmpty()) throw conflict("Occurrence already has an exception");
        String period = period(input.period());
        if (original.appointmentDate().equals(input.appointmentDate()) && original.roomId().equals(input.roomId())
                && original.period().equals(period)) throw conflict("The replacement must change the booking");
        if ("SCHEDULED".equals(original.status())) changeStatus(original, "RESCHEDULED", actor, key);
        var replacement = insert(UUID.randomUUID(), null, patient, input.roomId(), input.appointmentDate(), period, actor, key);
        recordException(claim.id(), original, replacement.occurrenceId(), "EXPLICIT_RESCHEDULE", input.reason(), actor, key);
        return exception(claim.id());
    }

    void changeStatus(Occurrence occurrence, String status, JwtAuthenticationToken actor, UUID correlation) {
        db.sql("""
                UPDATE schedule_occurrence SET status = :status, updated_at = CURRENT_TIMESTAMP WHERE occurrence_id = :id
                """).param("status", status).param("id", occurrence.occurrenceId()).update();
        writes.audit("OCCURRENCE_" + status, "SCHEDULE_OCCURRENCE", occurrence.occurrenceId(),
                occurrence.patientId(), actor, correlation);
    }

    void recordException(UUID id, Occurrence original, UUID replacement, String type, String reason,
                         JwtAuthenticationToken actor, UUID key) {
        db.sql("""
                INSERT INTO schedule_exception (exception_id, occurrence_id, replacement_occurrence_id,
                    exception_type, reason, recorded_by_user_id)
                VALUES (:id, :original, :replacement, :type, :reason, :actor)
                """).param("id", id).param("original", original.occurrenceId()).param("replacement", replacement, Types.OTHER)
                .param("type", type).param("reason", reason.strip()).param("actor", actorId(actor)).update();
        writes.audit("SCHEDULE_EXCEPTION_RECORDED", "SCHEDULE_EXCEPTION", id, original.patientId(), actor, key);
    }

    ExceptionRecord exception(UUID id) {
        return db.sql("SELECT * FROM schedule_exception WHERE exception_id = :id").param("id", id)
                .query(ExceptionRecord.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule exception not found"));
    }

    List<ExceptionRecord> exceptionsFor(UUID id) {
        return db.sql("SELECT * FROM schedule_exception WHERE occurrence_id = :id").param("id", id)
                .query(ExceptionRecord.class).list();
    }

    static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A reason is required");
        }
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    record SlotBooking(UUID patientId, UUID roomId, String period, int dayOfWeek,
                       LocalDate effectiveFrom, LocalDate effectiveUntil) {}
    private record OutcomeRequest(UUID occurrenceId, StatusInput input) {}
}
