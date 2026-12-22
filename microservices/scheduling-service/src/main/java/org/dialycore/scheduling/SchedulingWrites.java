package org.dialycore.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.dialycore.security.AttendanceEvent;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
class SchedulingWrites {
    private final JdbcClient db;
    private final JsonMapper json;

    SchedulingWrites(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    void lockPlanning() {
        // This lock is transaction-scoped across replicas. Each capacity count runs after acquisition.
        db.sql("LOCK TABLE room IN SHARE ROW EXCLUSIVE MODE").update();
    }

    Claim claim(String operation, UUID key, Object body, JwtAuthenticationToken actor) {
        var id = UUID.randomUUID();
        var encoded = json.writeValueAsString(body);
        var request = db.sql("""
                INSERT INTO scheduling_request (actor_id, operation, request_key, request_body, result_id)
                VALUES (:actor, :op, :key, CAST(:body AS jsonb), :id) ON CONFLICT DO NOTHING
                """).param("actor", actorId(actor)).param("op", operation).param("key", key)
                .param("body", encoded).param("id", id);
        if (request.update() == 1) return new Claim(id, true);
        return db.sql("""
                SELECT result_id FROM scheduling_request WHERE actor_id = :actor AND operation = :op
                    AND request_key = :key AND request_body = CAST(:body AS jsonb)
                """).param("actor", actorId(actor)).param("op", operation).param("key", key)
                .param("body", encoded).query(UUID.class).optional().map(existing -> new Claim(existing, false))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency key was already used for different request data"));
    }

    void audit(String action, String entity, UUID id, UUID patient, JwtAuthenticationToken actor, UUID correlation) {
        audit(action, entity, id, patient, "STAFF", actorId(actor), actor.getName(), correlation);
    }

    void auditWorkloadLookup(UUID id, UUID patient, String workload) {
        audit("SCHEDULING_RECORD_READ", "INTERNAL_OCCURRENCE_REFERENCE", id, patient,
                "SERVICE", null, workload, UUID.randomUUID());
    }

    private void audit(String action, String entity, UUID id, UUID patient, String actorType, UUID actorId,
                       String actorName, UUID correlation) {
        var event = auditPayload(action, entity, id, patient, actorType, actorId, actorName, correlation);
        appendAudit(action, event);
    }

    void auditAttendance(AttendanceEvent confirmation, String workload, AttendanceEvent.Outcome outcome, String reason) {
        String action = outcome == AttendanceEvent.Outcome.CONFIRMED ? "OCCURRENCE_ATTENDED" : "ATTENDANCE_CONFLICT";
        var event = auditPayload(action, "SCHEDULE_OCCURRENCE", confirmation.occurrenceId(), confirmation.patientId(),
                "SERVICE", null, workload, confirmation.eventId());
        event.put("outcome", outcome == AttendanceEvent.Outcome.CONFIRMED ? "SUCCESS" : "CONFLICT");
        if (reason != null) event.put("reason", reason);
        var metadata = event.putObject("metadata");
        metadata.put("initiating_nurse_id", confirmation.nurseId().toString());
        metadata.put("treatment_session_id", confirmation.treatmentSessionId().toString());
        appendAudit(action, event);
    }

    private ObjectNode auditPayload(String action, String entity, UUID id, UUID patient, String actorType, UUID actorId,
                                    String actorName, UUID correlation) {
        var event = json.createObjectNode();
        event.put("source_service", "scheduling-service");
        event.put("event_category", "CLINICAL");
        event.put("action", action);
        event.put("outcome", "SUCCESS");
        event.put("actor_type", actorType);
        if (actorId != null) event.put("actor_user_id", actorId.toString());
        event.put("actor_name_snapshot", actorName);
        event.put("entity_type", entity);
        event.put("entity_id", id.toString());
        if (patient != null) event.put("patient_id", patient.toString());
        event.put("correlation_id", correlation.toString());
        event.put("occurred_at", Instant.now().toString());
        return event;
    }

    private void appendAudit(String action, ObjectNode event) {
        db.sql("""
                INSERT INTO outbox_event (event_id, event_type, payload)
                VALUES (:id, :type, CAST(:payload AS jsonb))
                """).param("id", UUID.randomUUID()).param("type", action)
                .param("payload", json.writeValueAsString(event)).update();
    }

    static UUID actorId(JwtAuthenticationToken actor) {
        return UUID.fromString(actor.getToken().getSubject());
    }

    record Claim(UUID id, boolean created) {}
}
