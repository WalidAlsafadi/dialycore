package org.dialycore.laboratory;

import java.sql.Types;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class LaboratoryAudit {
    private final JdbcClient db;

    LaboratoryAudit(JdbcClient db) {
        this.db = db;
    }

    void record(Action action, UUID patient, UUID actor, UUID resource, UUID correlation) {
        try {
            db.sql("""
                    INSERT INTO outbox_event (event_id, event_type, payload)
                    VALUES (:event, :action, jsonb_strip_nulls(jsonb_build_object(
                        'source_service', 'laboratory-service', 'event_category', CAST(:category AS text),
                        'action', CAST(:action AS text), 'outcome', 'SUCCESS', 'actor_type', 'STAFF',
                        'actor_user_id', CAST(:actor AS uuid), 'patient_id', CAST(:patient AS uuid),
                        'entity_type', CAST(:entity AS text), 'entity_id', CAST(:resource AS uuid),
                        'correlation_id', CAST(:correlation AS uuid), 'occurred_at', CURRENT_TIMESTAMP)))
                    """).param("event", UUID.randomUUID()).param("action", action.name())
                    .param("category", action.mutation ? "CLINICAL_MUTATION" : "CLINICAL_READ")
                    .param("entity", action.entity).param("actor", actor).param("patient", patient)
                    .param("resource", resource, Types.OTHER).param("correlation", correlation).update();
        } catch (DataAccessException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Laboratory audit storage is unavailable", unavailable);
        }
    }

    enum Action {
        INVESTIGATION_CREATED("LAB_INVESTIGATION", true),
        INVESTIGATION_READ("LAB_INVESTIGATION", false),
        INVESTIGATIONS_READ("LAB_INVESTIGATION", false),
        RESULT_RECORDED("LAB_RESULT_VERSION", true),
        RESULT_CORRECTED("LAB_RESULT_VERSION", true),
        RESULT_READ("LAB_RESULT_VERSION", false),
        RESULTS_READ("LAB_INVESTIGATION", false),
        SEROLOGY_CREATED("VIRAL_SEROLOGY", true),
        SEROLOGY_READ("VIRAL_SEROLOGY", false),
        SEROLOGIES_READ("VIRAL_SEROLOGY", false),
        SEROLOGY_RESULT_RECORDED("SEROLOGY_RESULT_VERSION", true),
        SEROLOGY_RESULT_CORRECTED("SEROLOGY_RESULT_VERSION", true),
        SEROLOGY_RESULT_READ("SEROLOGY_RESULT_VERSION", false),
        SEROLOGY_RESULTS_READ("VIRAL_SEROLOGY", false),
        CULTURE_CREATED("CULTURE", true),
        CULTURE_READ("CULTURE", false),
        CULTURES_READ("CULTURE", false),
        CULTURE_REPORT_RECORDED("CULTURE_REPORT_VERSION", true),
        CULTURE_REPORT_CORRECTED("CULTURE_REPORT_VERSION", true),
        CULTURE_REPORT_READ("CULTURE_REPORT_VERSION", false),
        CULTURE_REPORTS_READ("CULTURE", false);

        private final String entity;
        private final boolean mutation;

        Action(String entity, boolean mutation) {
            this.entity = entity;
            this.mutation = mutation;
        }
    }
}
