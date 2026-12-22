package org.dialycore.scheduling;

import static org.dialycore.scheduling.ScheduleModels.*;
import static org.dialycore.scheduling.SchedulingWrites.actorId;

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
class ScheduleResources {
    private static final String OVERRIDES = """
            SELECT o.*, o.available_machines < (
                SELECT count(*) FROM schedule_occurrence s WHERE s.room_id = o.room_id
                  AND s.appointment_date = o.effective_date AND s.period = o.period
                  AND s.status IN ('SCHEDULED', 'ATTENDED')
            ) AS capacity_conflict FROM room_capacity_override o
            """;
    private final JdbcClient db;
    private final SchedulingWrites writes;

    ScheduleResources(JdbcClient db, SchedulingWrites writes) {
        this.db = db;
        this.writes = writes;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    Room create(RoomInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("ROOM_CREATE", key, input, actor);
        if (claim.created()) {
            writes.lockPlanning();
            try {
                db.sql("""
                        INSERT INTO room (room_id, room_name, machine_capacity, created_by_user_id, updated_by_user_id)
                        VALUES (:id, :name, :capacity, :actor, :actor)
                        """).param("id", claim.id()).param("name", input.roomName().strip())
                        .param("capacity", input.machineCapacity()).param("actor", actorId(actor)).update();
            } catch (DuplicateKeyException exception) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Room name already exists");
            }
            writes.audit("ROOM_CREATED", "ROOM", claim.id(), null, actor, key);
        }
        return room(claim.id());
    }

    Room room(UUID id) {
        return db.sql("SELECT * FROM room WHERE room_id = :id").param("id", id).query(Room.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Room not found"));
    }

    List<Room> rooms(int limit, int offset) {
        return db.sql("SELECT * FROM room ORDER BY room_name, room_id LIMIT :limit OFFSET :offset")
                .param("limit", limit).param("offset", offset).query(Room.class).list();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    CapacityOverride override(UUID roomId, OverrideInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("CAPACITY_OVERRIDE", key, new OverrideRequest(roomId, input), actor);
        if (claim.created()) {
            writes.lockPlanning();
            requireActiveRoom(roomId);
            db.sql("""
                    INSERT INTO room_capacity_override
                        (override_id, room_id, effective_date, period, available_machines, reason, created_by_user_id)
                    VALUES (:id, :room, :date, :period, :machines, :reason, :actor)
                    """).param("id", claim.id()).param("room", roomId).param("date", input.effectiveDate())
                    .param("period", period(input.period())).param("machines", input.availableMachines())
                    .param("reason", input.reason().strip()).param("actor", actorId(actor)).update();
            writes.audit("ROOM_CAPACITY_OVERRIDDEN", "ROOM_CAPACITY_OVERRIDE", claim.id(), null, actor, key);
        }
        return db.sql(OVERRIDES + " WHERE o.override_id = :id")
                .param("id", claim.id()).query(CapacityOverride.class).single();
    }

    List<CapacityOverride> overrides(UUID roomId, LocalDate date) {
        room(roomId);
        return db.sql(OVERRIDES + """
                 WHERE o.room_id = :id AND o.effective_date = :date ORDER BY o.sequence_number DESC
                """).param("id", roomId).param("date", date).query(CapacityOverride.class).list();
    }

    void requireSpace(UUID roomId, LocalDate date, String period) {
        var room = requireActiveRoom(roomId);
        int available = db.sql("""
                SELECT available_machines FROM room_capacity_override WHERE room_id = :room AND effective_date = :date
                    AND period = :period ORDER BY sequence_number DESC LIMIT 1
                """).param("room", roomId).param("date", date).param("period", period).query(Integer.class)
                .optional().orElse(room.machineCapacity());
        long occupied = db.sql("""
                SELECT count(*) FROM schedule_occurrence WHERE room_id = :room AND appointment_date = :date
                    AND period = :period AND status IN ('SCHEDULED', 'ATTENDED')
                """).param("room", roomId).param("date", date).param("period", period).query(Long.class).single();
        if (occupied >= available) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Room capacity is exhausted for this date and period");
        }
    }

    Room requireActiveRoom(UUID id) {
        var room = room(id);
        if (!room.isActive()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Room is inactive");
        return room;
    }

    private record OverrideRequest(UUID roomId, OverrideInput input) {}
}
