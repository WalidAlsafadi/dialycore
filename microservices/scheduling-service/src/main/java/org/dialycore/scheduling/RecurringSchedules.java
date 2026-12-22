package org.dialycore.scheduling;

import static org.dialycore.scheduling.ScheduleModels.*;
import static org.dialycore.scheduling.ScheduleOccurrences.conflict;
import static org.dialycore.scheduling.ScheduleOccurrences.requireReason;
import static org.dialycore.scheduling.SchedulingWrites.actorId;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class RecurringSchedules {
    private final JdbcClient db;
    private final SchedulingWrites writes;
    private final ScheduleResources rooms;
    private final SchedulingPatients patients;
    private final ScheduleOccurrences occurrences;
    private final Clock clock;

    RecurringSchedules(JdbcClient db, SchedulingWrites writes, ScheduleResources rooms, SchedulingPatients patients,
                       ScheduleOccurrences occurrences, Clock clock) {
        this.db = db;
        this.writes = writes;
        this.rooms = rooms;
        this.patients = patients;
        this.occurrences = occurrences;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    RecurrenceView create(ScheduleInput input, UUID key, JwtAuthenticationToken actor) {
        validateSlots(input.slots());
        var claim = writes.claim("RECURRENCE_CREATE", key, input, actor);
        if (!claim.created()) return get(claim.id());
        patients.verify(input.patientId(), key, actor);
        writes.lockPlanning();
        var current = db.sql("""
                SELECT * FROM recurring_schedule WHERE patient_id = :patient AND effective_until IS NULL
                """).param("patient", input.patientId()).query(Recurrence.class).optional().orElse(null);
        for (var slot : input.slots()) rooms.requireActiveRoom(slot.roomId());
        int version = 1;
        if (current != null) {
            if (!current.scheduleId().equals(input.replacesScheduleId())) {
                throw conflict("Supply the most recent schedule ID when creating a replacement");
            }
            requireReason(input.reason());
            if (!input.effectiveFrom().isAfter(current.effectiveFrom()) || !input.effectiveFrom().isAfter(LocalDate.now(clock))) {
                throw conflict("Replacement must start on a later, future date");
            }
            db.sql("""
                    UPDATE recurring_schedule SET status = 'SUPERSEDED', effective_until = :until,
                        updated_at = CURRENT_TIMESTAMP WHERE schedule_id = :id
                    """).param("until", input.effectiveFrom()).param("id", current.scheduleId()).update();
            version = current.version() + 1;
        } else if (input.replacesScheduleId() != null) {
            throw conflict("There is no current schedule to replace");
        }
        db.sql("""
                INSERT INTO recurring_schedule (schedule_id, patient_id, version, effective_from, status, created_by_user_id)
                VALUES (:id, :patient, :version, :from, 'OPEN', :actor)
                """).param("id", claim.id()).param("patient", input.patientId()).param("version", version)
                .param("from", input.effectiveFrom()).param("actor", actorId(actor)).update();
        for (var slot : input.slots()) {
            db.sql("""
                    INSERT INTO schedule_slot (slot_id, schedule_id, room_id, day_of_week, period, planned_duration_hours)
                    VALUES (:slot, :schedule, :room, :day, :period, :duration)
                    """).param("slot", UUID.randomUUID()).param("schedule", claim.id()).param("room", slot.roomId())
                    .param("day", slot.dayOfWeek()).param("period", period(slot.period()))
                    .param("duration", slot.plannedDurationHours()).update();
        }
        var result = get(claim.id());
        if (current != null) reviseBookings(current, result.slots(), input, actor, key);
        writes.audit("RECURRING_SCHEDULE_VERSION_CREATED", "RECURRING_SCHEDULE", claim.id(), input.patientId(), actor, key);
        return result;
    }

    private void reviseBookings(Recurrence current, List<Slot> newSlots, ScheduleInput input,
                                JwtAuthenticationToken actor, UUID key) {
        var oldSlots = slots(current.scheduleId());
        var affected = db.sql("""
                SELECT o.* FROM schedule_occurrence o JOIN schedule_slot s USING (slot_id)
                WHERE s.schedule_id = :schedule AND o.appointment_date >= :start AND o.status = 'SCHEDULED'
                ORDER BY o.appointment_date, o.occurrence_id
                """).param("schedule", current.scheduleId()).param("start", input.effectiveFrom())
                .query(Occurrence.class).list();
        var revisions = affected.stream().map(original ->
                new Revision(original, replacementSlot(original, oldSlots, newSlots))).toList();

        // Release affected reservations first, so a capacity-neutral room change succeeds atomically.
        for (var revision : revisions) {
            occurrences.changeStatus(revision.original(), revision.slot() == null ? "CANCELLED" : "RESCHEDULED", actor, key);
        }
        for (var revision : revisions) {
            var original = revision.original();
            var target = revision.slot();
            UUID replacement = null;
            if (target != null) {
                replacement = occurrences.insert(UUID.randomUUID(), target.slotId(), original.patientId(), target.roomId(),
                        original.appointmentDate(), target.period(), actor, key).occurrenceId();
            }
            occurrences.recordException(UUID.randomUUID(), original, replacement, "RECURRENCE_REVISION", input.reason(), actor, key);
        }
    }

    static Slot replacementSlot(Occurrence original, List<Slot> oldSlots, List<Slot> newSlots) {
        int day = original.appointmentDate().getDayOfWeek().getValue();
        var targets = newSlots.stream().filter(slot -> slot.dayOfWeek() == day).toList();
        for (var target : targets) {
            if (target.period().equals(original.period())) return target;
        }
        var oldPeriods = oldSlots.stream().filter(slot -> slot.dayOfWeek() == day).map(Slot::period).toList();
        if (oldPeriods.size() == 1 && targets.size() == 1) return targets.getFirst();
        if (targets.stream().anyMatch(target -> !oldPeriods.contains(target.period()))) {
            throw conflict("The recurring period change is ambiguous for an existing booking");
        }
        return null;
    }

    private static void validateSlots(List<SlotInput> slots) {
        var seen = new HashSet<SlotTime>();
        for (var slot : slots) {
            if (!seen.add(new SlotTime(slot.dayOfWeek(), period(slot.period())))) {
                throw conflict("A schedule version already includes that weekday and period");
            }
        }
    }

    RecurrenceView get(UUID id) {
        var recurrence = db.sql("SELECT * FROM recurring_schedule WHERE schedule_id = :id").param("id", id)
                .query(Recurrence.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurring schedule not found"));
        return new RecurrenceView(recurrence, slots(id));
    }

    List<Recurrence> history(UUID patient, int limit, int offset) {
        return db.sql("""
                SELECT * FROM recurring_schedule WHERE patient_id = :patient ORDER BY version DESC LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(Recurrence.class).list();
    }

    private List<Slot> slots(UUID scheduleId) {
        return db.sql("""
                SELECT * FROM schedule_slot WHERE schedule_id = :id ORDER BY day_of_week, period
                """).param("id", scheduleId).query(Slot.class).list();
    }

    private record SlotTime(int weekday, String period) {}
    private record Revision(Occurrence original, Slot slot) {}
}
