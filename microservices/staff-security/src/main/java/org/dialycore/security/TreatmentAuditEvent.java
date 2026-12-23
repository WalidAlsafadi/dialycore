package org.dialycore.security;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** The Treatment ingestion contract carries no clinical text or arbitrary metadata. */
public record TreatmentAuditEvent(UUID eventId, String sourceService, Action action, UUID actorUserId,
                                  UUID patientId, UUID entityId, UUID correlationId, OffsetDateTime occurredAt,
                                  UUID sessionId, Integer revision) {
    public static final String PATH = "/internal/audit/events";

    public TreatmentAuditEvent {
        if (occurredAt != null) {
            occurredAt = occurredAt.withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        }
    }

    public boolean valid() {
        if (eventId == null || action == null || actorUserId == null || patientId == null || occurredAt == null
                || (entityId == null) != action.collection) return false;
        return switch (action.entityType) {
            case "VASCULAR_ACCESS" -> sessionId == null && revision == null;
            case "TREATMENT_SHEET" -> entityId.equals(sessionId) && revision != null && revision >= 0;
            default -> sessionId != null && revision != null && revision >= 0;
        };
    }

    public record Acknowledgment(UUID eventId) {}

    public enum Action {
        SHEET_CREATED("TREATMENT_SHEET", false, false),
        SHEET_UPDATED("TREATMENT_SHEET", false, false),
        SHEET_SIGNED("TREATMENT_SHEET", false, false),
        SHEET_LABORATORY_REFERENCE_READ("TREATMENT_SHEET", true, false),
        VASCULAR_ACCESS_REGISTERED("VASCULAR_ACCESS", false, false),
        VASCULAR_ACCESS_PRIMARY_CLEARED("VASCULAR_ACCESS", false, false),
        VASCULAR_ACCESS_PRIMARY_SELECTED("VASCULAR_ACCESS", false, false),
        VASCULAR_ACCESS_ENDED("VASCULAR_ACCESS", false, false),
        VASCULAR_ACCESS_READ("VASCULAR_ACCESS", true, false),
        VASCULAR_ACCESS_HISTORY_READ("VASCULAR_ACCESS", true, true),
        SESSION_COMPLICATION_RECORDED("SESSION_COMPLICATION", false, false),
        SESSION_COMPLICATION_READ("SESSION_COMPLICATION", true, false),
        SESSION_COMPLICATIONS_READ("SESSION_COMPLICATION", true, true),
        SESSION_INTERVENTION_RECORDED("SESSION_INTERVENTION", false, false),
        SESSION_INTERVENTION_READ("SESSION_INTERVENTION", true, false),
        SESSION_INTERVENTIONS_READ("SESSION_INTERVENTION", true, true);

        private final String entityType;
        private final boolean read;
        private final boolean collection;

        Action(String entityType, boolean read, boolean collection) {
            this.entityType = entityType;
            this.read = read;
            this.collection = collection;
        }

        public String entityType() {
            return entityType;
        }

        public String category() {
            return read ? "CLINICAL_READ" : "CLINICAL_MUTATION";
        }
    }
}
