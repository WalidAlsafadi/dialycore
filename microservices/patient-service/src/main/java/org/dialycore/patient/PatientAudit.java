package org.dialycore.patient;

import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
class PatientAudit {
    private final JdbcClient db;
    private final JsonMapper json;

    PatientAudit(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    static UUID actorId(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    void record(String action, String entity, UUID id, UUID patient, UUID actor) {
        var payload = json.createObjectNode();
        payload.put("source_service", "patient-service");
        payload.put("event_category", "CLINICAL");
        payload.put("action", action);
        payload.put("outcome", "SUCCESS");
        payload.put("actor_type", "STAFF");
        payload.put("actor_user_id", actor.toString());
        payload.put("patient_id", patient.toString());
        payload.put("entity_type", entity);
        payload.put("entity_id", id.toString());
        payload.put("correlation_id", UUID.randomUUID().toString());
        payload.put("occurred_at", Instant.now().toString());
        try {
            db.sql("""
                    INSERT INTO outbox_event (event_id, event_type, payload)
                    VALUES (:id, :event, CAST(:payload AS jsonb))
                    """).param("id", UUID.randomUUID()).param("event", action)
                    .param("payload", json.writeValueAsString(payload)).update();
        } catch (DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient audit storage is unavailable", failure);
        }
    }
}
