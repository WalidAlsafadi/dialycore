package org.dialycore.treatment;

import static org.dialycore.treatment.TreatmentAudit.actorId;

import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class SessionEvents {
    private final JdbcClient db;
    private final TreatmentAudit audit;

    SessionEvents(JdbcClient db, TreatmentAudit audit) {
        this.db = db;
        this.audit = audit;
    }

    @Transactional
    SessionComplication recordComplication(UUID session, SessionComplication.Create input, JwtAuthenticationToken actor,
                                           UUID key, UUID request) {
        var sheet = lockSheet(session);
        var replay = db.sql("""
                SELECT * FROM session_complication
                WHERE session_id = :session AND recorded_by_user_id = :actor AND request_key = :key
                """).param("session", session).param("actor", actorId(actor)).param("key", key)
                .query(SessionComplication.class).optional();
        if (replay.isPresent()) {
            var prior = replay.get();
            if (!prior.complicationType().equals(input.complicationType()) || !prior.severity().equals(input.severity())
                    || !Objects.equals(prior.outcome(), input.outcome()) || !prior.occurredAt().isEqual(input.occurredAt())) {
                throw reusedKey();
            }
            audit.sessionEvent("SESSION_COMPLICATION_READ", session, sheet.revision(), prior.complicationId(), null, actor, request);
            return prior;
        }
        sheet.requireRecordable();
        var entry = db.sql("""
                INSERT INTO session_complication
                    (complication_id, session_id, complication_type, severity, outcome, occurred_at, recorded_by_user_id, request_key)
                VALUES (:id, :session, :type, :severity, :outcome, :occurred, :actor, :key) RETURNING *
                """).param("id", UUID.randomUUID()).param("session", session).param("type", input.complicationType())
                .param("severity", input.severity()).param("outcome", input.outcome(), Types.VARCHAR)
                .param("occurred", input.occurredAt()).param("actor", actorId(actor)).param("key", key)
                .query(SessionComplication.class).single();
        audit.sessionEvent("SESSION_COMPLICATION_RECORDED", session, advanceRevision(session), entry.complicationId(), null, actor, request);
        return entry;
    }

    @Transactional
    SessionIntervention recordIntervention(UUID session, SessionIntervention.Create input, JwtAuthenticationToken actor,
                                           UUID key, UUID request) {
        var sheet = lockSheet(session);
        var replay = db.sql("""
                SELECT * FROM session_intervention
                WHERE session_id = :session AND performed_by_user_id = :actor AND request_key = :key
                """).param("session", session).param("actor", actorId(actor)).param("key", key)
                .query(SessionIntervention.class).optional();
        if (replay.isPresent()) {
            var prior = replay.get();
            if (!Objects.equals(prior.complicationId(), input.complicationId())
                    || !prior.interventionType().equals(input.interventionType()) || !prior.description().equals(input.description())
                    || !Objects.equals(prior.patientResponse(), input.patientResponse()) || !prior.performedAt().isEqual(input.performedAt())) {
                throw reusedKey();
            }
            audit.sessionEvent("SESSION_INTERVENTION_READ", session, sheet.revision(), null, prior.interventionId(), actor, request);
            return prior;
        }
        sheet.requireRecordable();
        if (input.complicationId() != null && findComplication(session, input.complicationId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Complication does not belong to this treatment sheet");
        }
        var entry = db.sql("""
                INSERT INTO session_intervention (intervention_id, session_id, complication_id, intervention_type,
                    description, patient_response, performed_at, performed_by_user_id, request_key)
                VALUES (:id, :session, :complication, :type, :description, :response, :performed, :actor, :key) RETURNING *
                """).param("id", UUID.randomUUID()).param("session", session).param("complication", input.complicationId(), Types.OTHER)
                .param("type", input.interventionType()).param("description", input.description())
                .param("response", input.patientResponse(), Types.VARCHAR).param("performed", input.performedAt())
                .param("actor", actorId(actor)).param("key", key).query(SessionIntervention.class).single();
        audit.sessionEvent("SESSION_INTERVENTION_RECORDED", session, advanceRevision(session), null, entry.interventionId(), actor, request);
        return entry;
    }

    SessionComplication complication(UUID session, UUID id, JwtAuthenticationToken actor, UUID request) {
        var sheet = readSheet(session);
        var entry = findComplication(session, id).orElseThrow(() -> missing("Complication"));
        audit.sessionEvent("SESSION_COMPLICATION_READ", session, sheet.revision(), id, null, actor, request);
        return entry;
    }

    SessionIntervention intervention(UUID session, UUID id, JwtAuthenticationToken actor, UUID request) {
        var sheet = readSheet(session);
        var entry = db.sql("SELECT * FROM session_intervention WHERE session_id = :session AND intervention_id = :id")
                .param("session", session).param("id", id).query(SessionIntervention.class).optional()
                .orElseThrow(() -> missing("Intervention"));
        audit.sessionEvent("SESSION_INTERVENTION_READ", session, sheet.revision(), null, id, actor, request);
        return entry;
    }

    List<SessionComplication> complications(UUID session, int limit, int offset, JwtAuthenticationToken actor, UUID request) {
        var sheet = readSheet(session);
        var entries = db.sql("""
                SELECT * FROM session_complication WHERE session_id = :session
                ORDER BY occurred_at DESC, complication_id LIMIT :limit OFFSET :offset
                """).param("session", session).param("limit", limit).param("offset", offset)
                .query(SessionComplication.class).list();
        audit.sessionEvent("SESSION_COMPLICATIONS_READ", session, sheet.revision(), null, null, actor, request);
        return entries;
    }

    List<SessionIntervention> interventions(UUID session, int limit, int offset, JwtAuthenticationToken actor, UUID request) {
        var sheet = readSheet(session);
        var entries = db.sql("""
                SELECT * FROM session_intervention WHERE session_id = :session
                ORDER BY performed_at DESC, intervention_id LIMIT :limit OFFSET :offset
                """).param("session", session).param("limit", limit).param("offset", offset)
                .query(SessionIntervention.class).list();
        audit.sessionEvent("SESSION_INTERVENTIONS_READ", session, sheet.revision(), null, null, actor, request);
        return entries;
    }

    private Optional<SessionComplication> findComplication(UUID session, UUID id) {
        return db.sql("SELECT * FROM session_complication WHERE session_id = :session AND complication_id = :id")
                .param("session", session).param("id", id).query(SessionComplication.class).optional();
    }

    private Sheet readSheet(UUID session) {
        return sheet(session, "");
    }

    private Sheet lockSheet(UUID session) {
        // Signing and normal sheet updates acquire the same row lock through UPDATE.
        return sheet(session, " FOR NO KEY UPDATE");
    }

    private Sheet sheet(UUID session, String lock) {
        return db.sql("""
                SELECT revision, clinical_state, signed_at IS NOT NULL AS signed
                FROM dialysis_sessions WHERE session_id = :id AND kind = 'PERFORMED' AND clinical_state IS NOT NULL
                """ + lock).param("id", session)
                .query((row, index) -> new Sheet(row.getInt("revision"),
                        TreatmentSheet.State.valueOf(row.getString("clinical_state")), row.getBoolean("signed")))
                .optional().orElseThrow(() -> missing("Treatment sheet"));
    }

    private int advanceRevision(UUID session) {
        return db.sql("UPDATE dialysis_sessions SET revision = revision + 1 WHERE session_id = :id RETURNING revision")
                .param("id", session).query(Integer.class).single();
    }

    private static ResponseStatusException missing(String entity) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, entity + " not found");
    }

    private static ResponseStatusException reusedKey() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data");
    }

    private record Sheet(int revision, TreatmentSheet.State state, boolean signed) {
        void requireRecordable() {
            if (signed || state == TreatmentSheet.State.DRAFT) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Session events require a started, unsigned treatment sheet");
            }
        }
    }
}
