package org.dialycore.orders;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

@Component
class OrderWrites {
    private final JdbcClient db;
    private final JsonMapper json;

    OrderWrites(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    Claim claim(String operation, UUID key, Object body, JwtAuthenticationToken actor) {
        var id = UUID.randomUUID();
        var encoded = json.writeValueAsString(body);
        boolean created = db.sql("""
                INSERT INTO order_request (actor_id, operation, request_key, request_body, result_id)
                VALUES (:actor, :operation, :key, CAST(:body AS jsonb), :id)
                ON CONFLICT DO NOTHING
                """).param("actor", actorId(actor)).param("operation", operation).param("key", key)
                .param("body", encoded).param("id", id).update() == 1;
        if (created) return new Claim(id, true);
        return db.sql("""
                SELECT result_id FROM order_request WHERE actor_id = :actor AND operation = :operation
                    AND request_key = :key AND request_body = CAST(:body AS jsonb)
                """).param("actor", actorId(actor)).param("operation", operation).param("key", key)
                .param("body", encoded).query(UUID.class).optional().map(existing -> new Claim(existing, false))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency key was already used for different request data"));
    }

    void audit(String action, String entity, UUID entityId, UUID patientId,
               JwtAuthenticationToken actor, UUID correlation) {
        var event = json.createObjectNode();
        event.put("source_service", "orders-service");
        event.put("event_category", "CLINICAL");
        event.put("action", action);
        event.put("outcome", "SUCCESS");
        event.put("actor_type", "STAFF");
        event.put("actor_user_id", actorId(actor).toString());
        event.put("actor_name_snapshot", actor.getName());
        event.put("entity_type", entity);
        event.put("entity_id", entityId.toString());
        if (patientId != null) event.put("patient_id", patientId.toString());
        event.put("correlation_id", correlation.toString());
        event.put("occurred_at", Instant.now().toString());
        db.sql("""
                INSERT INTO outbox_event (event_id, event_type, payload)
                VALUES (:id, :type, CAST(:payload AS jsonb))
                """).param("id", UUID.randomUUID()).param("type", action)
                .param("payload", json.writeValueAsString(event)).update();
    }

    static UUID actorId(JwtAuthenticationToken actor) {
        return UUID.fromString(actor.getToken().getSubject());
    }

    record Claim(UUID resourceId, boolean created) {}
}
