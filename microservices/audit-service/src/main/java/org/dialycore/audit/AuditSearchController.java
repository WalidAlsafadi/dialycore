package org.dialycore.audit;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AuditSearchController {
    static final String PATH = "/api/audit/events";
    static final int MAX_LIMIT = 100;

    private final JdbcClient db;

    AuditSearchController(JdbcClient db) {
        this.db = db;
    }

    /**
     * Newest first. Reading the history is itself recorded, in the same transaction, so a search that cannot be
     * audited returns nothing.
     */
    @GetMapping(PATH)
    @Transactional
    public Page search(@RequestParam(required = false) UUID patientId,
                       @RequestParam(required = false) UUID actorUserId,
                       @RequestParam(required = false) String action,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                       @RequestParam(defaultValue = "50") int limit,
                       @RequestParam(defaultValue = "0") int offset,
                       JwtAuthenticationToken reader) {
        if (limit < 1 || limit > MAX_LIMIT || offset < 0 || (action != null && !action.matches("[A-Z_]{1,80}"))
                || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid audit search");
        }
        List<Entry> found = db.sql("""
                SELECT event_id, source_service, event_category, action, outcome, actor_user_id, actor_name_snapshot,
                       patient_id, entity_type, entity_id, occurred_at
                FROM audit_event
                WHERE (CAST(:patient AS uuid) IS NULL OR patient_id = :patient)
                  AND (CAST(:actor AS uuid) IS NULL OR actor_user_id = :actor)
                  AND (CAST(:action AS text) IS NULL OR action = :action)
                  AND (CAST(:from AS timestamptz) IS NULL OR occurred_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR occurred_at <= :to)
                ORDER BY occurred_at DESC, event_id
                LIMIT :fetch OFFSET :offset
                """).param("patient", patientId, Types.OTHER).param("actor", actorUserId, Types.OTHER)
                .param("action", action, Types.VARCHAR).param("from", from, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("to", to, Types.TIMESTAMP_WITH_TIMEZONE).param("fetch", limit + 1).param("offset", offset)
                .query((row, index) -> new Entry(row.getObject("event_id", UUID.class), row.getString("source_service"),
                        row.getString("event_category"), row.getString("action"), row.getString("outcome"),
                        row.getObject("actor_user_id", UUID.class), row.getString("actor_name_snapshot"),
                        row.getObject("patient_id", UUID.class), row.getString("entity_type"),
                        row.getObject("entity_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class)))
                .list();
        db.sql("""
                INSERT INTO audit_event (event_id, source_service, event_category, action, outcome, actor_type,
                    actor_user_id, actor_name_snapshot, patient_id, entity_type, occurred_at)
                VALUES (:id, 'audit-service', 'AUDIT', 'AUDIT_EVENTS_READ', 'SUCCESS', 'STAFF', :actor, :name,
                    :patient, 'AUDIT_EVENTS', CURRENT_TIMESTAMP)
                """).param("id", UUID.randomUUID()).param("actor", UUID.fromString(reader.getToken().getSubject()))
                .param("name", reader.getName()).param("patient", patientId, Types.OTHER).update();
        boolean more = found.size() > limit;
        return new Page(more ? found.subList(0, limit) : found, limit, offset, more);
    }

    record Entry(UUID eventId, String sourceService, String category, String action, String outcome, UUID actorUserId,
                 String actorName, UUID patientId, String entityType, UUID entityId, OffsetDateTime occurredAt) {}
    record Page(List<Entry> events, int limit, int offset, boolean more) {}
}
