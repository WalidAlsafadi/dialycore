package org.dialycore.treatment;

import java.sql.Types;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class TreatmentAudit {
    private final JdbcClient db;

    TreatmentAudit(JdbcClient db) {
        this.db = db;
    }

    static UUID actorId(JwtAuthenticationToken actor) {
        return UUID.fromString(actor.getToken().getSubject());
    }

    void sheet(String action, TreatmentSheet sheet, JwtAuthenticationToken actor, UUID requestId) {
        append(action, sheet.sessionId(), sheet.revision(), null, null, null, null, actor, requestId);
    }

    void access(String action, UUID patient, UUID access, JwtAuthenticationToken actor, UUID requestId) {
        append(action, null, null, access, patient, null, null, actor, requestId);
    }

    void sessionEvent(String action, UUID session, int revision, UUID complication, UUID intervention,
                      JwtAuthenticationToken actor, UUID requestId) {
        append(action, session, revision, null, null, complication, intervention, actor, requestId);
    }

    private void append(String action, UUID session, Integer revision, UUID access, UUID patient,
                        UUID complication, UUID intervention, JwtAuthenticationToken actor, UUID requestId) {
        try {
            db.sql("""
                    INSERT INTO treatment_audit_outbox (event_id, actor_id, actor_label, action,
                        session_id, revision, request_id, vascular_access_id, vascular_patient_id,
                        session_complication_id, session_intervention_id)
                    VALUES (:event, :actor, :name, :action, :session, :revision, :request, :access, :patient,
                        :complication, :intervention)
                    """).param("event", UUID.randomUUID()).param("actor", actorId(actor)).param("name", actor.getName())
                    .param("action", action).param("session", session, Types.OTHER).param("revision", revision, Types.INTEGER)
                    .param("request", requestId).param("access", access, Types.OTHER).param("patient", patient, Types.OTHER)
                    .param("complication", complication, Types.OTHER).param("intervention", intervention, Types.OTHER)
                    .update();
        } catch (DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Treatment audit storage is unavailable", failure);
        }
    }
}
