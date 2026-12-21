package org.dialycore.treatment;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
class TreatmentSheets {
    private final JdbcClient db;
    private final JsonMapper json;
    private final RowMapper<TreatmentSheet> rowMapper;

    TreatmentSheets(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
        this.rowMapper = (row, index) -> new TreatmentSheet(
                row.getObject("session_id", UUID.class),
                row.getObject("patient_id", UUID.class),
                TreatmentSheet.State.valueOf(row.getString("clinical_state")),
                row.getObject("planned_start_at", OffsetDateTime.class),
                row.getObject("started_at", OffsetDateTime.class),
                row.getObject("ended_at", OffsetDateTime.class),
                row.getString("termination_reason"),
                json.readValue(row.getString("clinical_values"), TreatmentSheet.Measurements.class),
                row.getInt("revision"),
                row.getObject("signed_by", UUID.class),
                row.getString("signer_name"),
                row.getObject("signed_at", OffsetDateTime.class));
    }

    @Transactional
    TreatmentSheet create(TreatmentSheet.Create body, JwtAuthenticationToken actor, UUID requestId) {
        var sheet = db.sql("""
                INSERT INTO dialysis_sessions
                    (session_id, patient_id, kind, planned_start_at, clinical_state, clinical_values)
                VALUES (:id, :patient, 'PERFORMED', :planned, 'DRAFT', '{}'::jsonb)
                RETURNING *
                """).param("id", UUID.randomUUID()).param("patient", body.patientId())
                .param("planned", body.plannedStartAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .query(rowMapper).single();
        audit("SHEET_CREATED", sheet, actor, requestId);
        return sheet;
    }

    TreatmentSheet get(UUID id) {
        return db.sql("SELECT * FROM dialysis_sessions WHERE session_id = :id AND clinical_state IS NOT NULL")
                .param("id", id).query(rowMapper).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Treatment sheet not found"));
    }

    List<TreatmentSheet> byPatient(UUID patientId, int limit, int offset) {
        return db.sql("""
                SELECT * FROM dialysis_sessions
                WHERE patient_id = :patient AND clinical_state IS NOT NULL
                ORDER BY created_at DESC, session_id LIMIT :limit OFFSET :offset
                """).param("patient", patientId).param("limit", limit).param("offset", offset)
                .query(rowMapper).list();
    }

    @Transactional
    TreatmentSheet update(UUID id, TreatmentSheet.Update body, JwtAuthenticationToken actor, UUID requestId) {
        if (!body.validTiming()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Session timing or termination reason is invalid");
        }
        var current = get(id);
        if (!current.state().canMoveTo(body.state())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Treatment state transition is unavailable");
        }
        var updated = db.sql("""
                UPDATE dialysis_sessions SET clinical_state = :state, started_at = :started, ended_at = :ended,
                    termination_reason = :reason, clinical_values = CAST(:measurements AS jsonb), revision = revision + 1
                WHERE session_id = :id AND revision = :revision AND signed_at IS NULL
                RETURNING *
                """).param("id", id).param("revision", body.revision()).param("state", body.state().name())
                .param("started", body.startedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("ended", body.endedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("reason", body.terminationReason(), Types.VARCHAR)
                .param("measurements", json.writeValueAsString(body.measurements()))
                .query(rowMapper).optional().orElseThrow(TreatmentSheets::changedOrLocked);
        audit("SHEET_UPDATED", updated, actor, requestId);
        return updated;
    }

    @Transactional
    TreatmentSheet sign(UUID id, TreatmentSheet.Sign body, JwtAuthenticationToken actor, UUID requestId) {
        if (!get(id).state().finished()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Finish the treatment before signing");
        }
        var signed = db.sql("""
                UPDATE dialysis_sessions SET signed_by = :actor, signer_name = :name,
                    signed_at = CURRENT_TIMESTAMP, revision = revision + 1
                WHERE session_id = :id AND revision = :revision AND signed_at IS NULL
                    AND clinical_state IN ('COMPLETED', 'TERMINATED_EARLY')
                RETURNING *
                """).param("actor", actorId(actor)).param("name", actor.getName())
                .param("id", id).param("revision", body.revision())
                .query(rowMapper).optional().orElseThrow(TreatmentSheets::changedOrLocked);
        audit("SHEET_SIGNED", signed, actor, requestId);
        return signed;
    }

    private void audit(String action, TreatmentSheet sheet, JwtAuthenticationToken actor, UUID requestId) {
        db.sql("""
                INSERT INTO treatment_audit_outbox
                    (event_id, actor_id, actor_label, action, session_id, revision, request_id)
                VALUES (:event, :actor, :name, :action, :session, :revision, :request)
                """).param("event", UUID.randomUUID()).param("actor", actorId(actor)).param("name", actor.getName())
                .param("action", action).param("session", sheet.sessionId()).param("revision", sheet.revision())
                .param("request", requestId).update();
    }

    private static UUID actorId(JwtAuthenticationToken actor) {
        return UUID.fromString(actor.getToken().getSubject());
    }

    private static ResponseStatusException changedOrLocked() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The treatment sheet changed or is locked");
    }
}
