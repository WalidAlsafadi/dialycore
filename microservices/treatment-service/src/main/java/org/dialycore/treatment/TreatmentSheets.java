package org.dialycore.treatment;

import static org.dialycore.treatment.TreatmentAudit.actorId;

import org.springframework.http.HttpStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
class TreatmentSheets {
    private final JdbcClient db;
    private final JsonMapper json;
    private final AttendanceDeliveries attendance;
    private final VascularAccesses accesses;
    private final TreatmentAudit audit;
    private final RowMapper<TreatmentSheet> rowMapper;

    TreatmentSheets(JdbcClient db, JsonMapper json, AttendanceDeliveries attendance, VascularAccesses accesses,
                    TreatmentAudit audit) {
        this.db = db;
        this.json = json;
        this.attendance = attendance;
        this.accesses = accesses;
        this.audit = audit;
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
                row.getObject("signed_at", OffsetDateTime.class),
                row.getObject("prescription_version_id", UUID.class),
                snapshot(row.getString("prescription_snapshot")),
                row.getObject("schedule_occurrence_id", UUID.class),
                row.getObject("vascular_access_id", UUID.class),
                accessSnapshot(row.getString("vascular_access_snapshot")));
    }

    @Transactional
    TreatmentSheet create(TreatmentSheet.Create body, JwtAuthenticationToken actor, UUID requestId, UUID key) {
        UUID id = UUID.randomUUID();
        if (key != null && db.sql("""
                INSERT INTO treatment_sheet_request (actor_id, request_key, patient_id, planned_start_at,
                    session_id, schedule_occurrence_id, vascular_access_id)
                VALUES (:actor, :key, :patient, :planned, :id, :occurrence, :access) ON CONFLICT DO NOTHING
                """).param("actor", actorId(actor)).param("key", key).param("patient", body.patientId())
                .param("planned", body.plannedStartAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", id).param("occurrence", body.scheduleOccurrenceId(), Types.OTHER)
                .param("access", body.vascularAccessId(), Types.OTHER).update() == 0) {
            return replay(body, actor, key).orElseThrow(TreatmentSheets::changedOrLocked);
        }
        if (body.vascularAccessId() != null) {
            accesses.verifyForTreatment(body.vascularAccessId(), body.patientId(), LocalDate.now(ZoneOffset.UTC));
        }
        var sheet = db.sql("""
                INSERT INTO dialysis_sessions
                    (session_id, patient_id, kind, planned_start_at, clinical_state, clinical_values,
                     schedule_occurrence_id, vascular_access_id)
                VALUES (:id, :patient, 'PERFORMED', :planned, 'DRAFT', '{}'::jsonb, :occurrence, :access)
                ON CONFLICT (schedule_occurrence_id) WHERE schedule_occurrence_id IS NOT NULL DO NOTHING
                RETURNING *
                """).param("id", id).param("patient", body.patientId())
                .param("planned", body.plannedStartAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("occurrence", body.scheduleOccurrenceId(), Types.OTHER)
                .param("access", body.vascularAccessId(), Types.OTHER)
                .query(rowMapper).optional().orElseThrow(TreatmentSheets::duplicateOccurrence);
        audit.sheet("SHEET_CREATED", sheet, actor, requestId);
        return sheet;
    }

    Optional<TreatmentSheet> replay(TreatmentSheet.Create body, JwtAuthenticationToken actor, UUID key) {
        if (key == null) return Optional.empty();
        return db.sql("""
                SELECT session_id, patient_id = :patient
                    AND planned_start_at IS NOT DISTINCT FROM CAST(:planned AS timestamptz)
                    AND schedule_occurrence_id IS NOT DISTINCT FROM CAST(:occurrence AS uuid)
                    AND vascular_access_id IS NOT DISTINCT FROM CAST(:access AS uuid) AS same_request
                FROM treatment_sheet_request WHERE actor_id = :actor AND request_key = :key
                """).param("actor", actorId(actor)).param("key", key).param("patient", body.patientId())
                .param("planned", body.plannedStartAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("occurrence", body.scheduleOccurrenceId(), Types.OTHER)
                .param("access", body.vascularAccessId(), Types.OTHER)
                .query((row, index) -> {
                    if (!row.getBoolean("same_request")) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data");
                    }
                    return row.getObject("session_id", UUID.class);
                }).optional().map(this::get);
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
    TreatmentSheet update(UUID id, TreatmentSheet.Update body, JwtAuthenticationToken actor, UUID requestId,
                          TreatmentSheet.PrescribedSettings verified) {
        if (!body.validTiming()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Session timing or termination reason is invalid");
        }
        var current = get(id);
        if (!current.state().canMoveTo(body.state())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Treatment state transition is unavailable");
        }
        if (current.revision() != body.revision() || current.signedAt() != null) throw changedOrLocked();
        boolean starting = current.state() == TreatmentSheet.State.DRAFT && body.state() == TreatmentSheet.State.IN_PROGRESS;
        UUID access = body.vascularAccessId() == null ? current.vascularAccessId() : body.vascularAccessId();
        boolean selectingAccess = !java.util.Objects.equals(access, current.vascularAccessId());
        if (selectingAccess && current.state() != TreatmentSheet.State.DRAFT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Vascular access can only be selected on a draft");
        }
        VascularAccess.Snapshot accessSnapshot = null;
        if (access != null && (starting || selectingAccess)) {
            var date = starting ? body.startedAt().toLocalDate() : LocalDate.now(ZoneOffset.UTC);
            var selected = accesses.verifyForTreatment(access, current.patientId(), date);
            if (starting) accessSnapshot = selected.snapshot();
        }
        var prescribed = verified == null ? current.prescriptionSnapshot() : verified;
        var values = json.valueToTree(body.measurements());
        if (prescribed != null && prescribed.dryWeightKg() != null) {
            var weight = body.measurements().targetWeightKg();
            if (weight != null && weight.compareTo(prescribed.dryWeightKg()) != 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                        "Recorded target weight must match the linked prescription");
            }
            if (values instanceof tools.jackson.databind.node.ObjectNode object) {
                object.put("targetWeightKg", prescribed.dryWeightKg());
            }
        }
        TreatmentSheet updated;
        try {
            updated = db.sql("""
                UPDATE dialysis_sessions SET clinical_state = :state, started_at = :started, ended_at = :ended,
                    termination_reason = :reason, clinical_values = CAST(:measurements AS jsonb),
                    prescription_version_id = coalesce(:version, prescription_version_id),
                    prescription_snapshot = coalesce(CAST(:snapshot AS jsonb), prescription_snapshot),
                    schedule_occurrence_id = coalesce(schedule_occurrence_id, :occurrence),
                    vascular_access_id = :access,
                    vascular_access_snapshot = coalesce(CAST(:accessSnapshot AS jsonb), vascular_access_snapshot),
                    revision = revision + 1
                WHERE session_id = :id AND revision = :revision AND signed_at IS NULL
                RETURNING *
                """).param("id", id).param("revision", body.revision()).param("state", body.state().name())
                .param("started", body.startedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("ended", body.endedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("reason", body.terminationReason(), Types.VARCHAR)
                .param("version", verified == null ? null : body.prescriptionVersionId(), Types.OTHER)
                .param("snapshot", verified == null ? null : json.writeValueAsString(verified), Types.VARCHAR)
                .param("occurrence", body.scheduleOccurrenceId(), Types.OTHER)
                .param("access", access, Types.OTHER)
                .param("accessSnapshot", accessSnapshot == null ? null : json.writeValueAsString(accessSnapshot), Types.VARCHAR)
                .param("measurements", json.writeValueAsString(values))
                .query(rowMapper).optional().orElseThrow(TreatmentSheets::changedOrLocked);
        } catch (DuplicateKeyException exception) {
            throw duplicateOccurrence();
        }
        audit.sheet("SHEET_UPDATED", updated, actor, requestId);
        if (starting && updated.scheduleOccurrenceId() != null) {
            attendance.enqueue(updated, actorId(actor));
        }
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
        audit.sheet("SHEET_SIGNED", signed, actor, requestId);
        return signed;
    }

    private TreatmentSheet.PrescribedSettings snapshot(String value) {
        return value == null ? null : json.readValue(value, TreatmentSheet.PrescribedSettings.class);
    }

    private VascularAccess.Snapshot accessSnapshot(String value) {
        return value == null ? null : json.readValue(value, VascularAccess.Snapshot.class);
    }

    private static ResponseStatusException changedOrLocked() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The treatment sheet changed or is locked");
    }

    private static ResponseStatusException duplicateOccurrence() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Scheduling occurrence is already linked to another treatment sheet");
    }
}
