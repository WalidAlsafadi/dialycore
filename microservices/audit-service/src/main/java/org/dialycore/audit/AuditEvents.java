package org.dialycore.audit;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.dialycore.security.TreatmentAuditEvent;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
class AuditEvents {
    private final JdbcClient db;

    AuditEvents(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    boolean append(TreatmentAuditEvent event) {
        int inserted = db.sql("""
                INSERT INTO audit_event (event_id, source_service, event_category, action, outcome,
                    actor_type, actor_user_id, patient_id, entity_type, entity_id, metadata, correlation_id, occurred_at)
                VALUES (:id, :source, :category, :action, 'SUCCESS', 'STAFF', :actor, :patient, :entityType, :entity,
                    jsonb_strip_nulls(jsonb_build_object('sessionId', CAST(:session AS uuid), 'revision', CAST(:revision AS integer))),
                    :correlation, :occurred)
                ON CONFLICT (event_id) DO NOTHING
                """).param("id", event.eventId()).param("source", event.sourceService()).param("category", event.action().category())
                .param("action", event.action().name()).param("actor", event.actorUserId()).param("patient", event.patientId())
                .param("entityType", event.action().entityType()).param("entity", event.entityId(), Types.OTHER)
                .param("session", event.sessionId(), Types.OTHER).param("revision", event.revision(), Types.INTEGER)
                .param("correlation", event.correlationId(), Types.OTHER).param("occurred", event.occurredAt()).update();
        if (inserted == 1) return true;

        var existing = db.sql("""
                SELECT event_id, source_service, action, actor_user_id, patient_id, entity_id, correlation_id, occurred_at,
                       (metadata->>'sessionId')::uuid AS session_id, (metadata->>'revision')::integer AS revision
                FROM audit_event WHERE event_id = :id AND source_service = :source
                """).param("id", event.eventId()).param("source", event.sourceService()).query((row, index) -> new TreatmentAuditEvent(
                        row.getObject("event_id", UUID.class), row.getString("source_service"),
                        TreatmentAuditEvent.Action.valueOf(row.getString("action")), row.getObject("actor_user_id", UUID.class),
                        row.getObject("patient_id", UUID.class), row.getObject("entity_id", UUID.class),
                        row.getObject("correlation_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class),
                        row.getObject("session_id", UUID.class), row.getObject("revision", Integer.class))).optional();
        if (existing.filter(event::equals).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Audit event ID already has different content");
        }
        return false;
    }
}
