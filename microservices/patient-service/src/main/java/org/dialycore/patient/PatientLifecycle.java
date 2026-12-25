package org.dialycore.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class PatientLifecycle {
    private final JdbcClient db;
    private final PatientRepository patients;
    private final PatientAudit audit;

    PatientLifecycle(JdbcClient db, PatientRepository patients, PatientAudit audit) {
        this.db = db;
        this.patients = patients;
        this.audit = audit;
    }

    @Transactional
    History change(UUID id, Change command, UUID actor) {
        var current = patients.state(id, true);
        validate(current.status(), command);
        var history = db.sql("""
                INSERT INTO patient_status_history
                    (id, patient_id, previous_status, new_status, reason, discontinuation_reason, changed_by_user_id)
                VALUES (:id, :patient, :before, :after, :reason, :discontinued, :actor)
                RETURNING *
                """).param("id", UUID.randomUUID()).param("patient", id).param("before", current.status(), Types.VARCHAR)
                .param("after", command.status().name()).param("reason", command.reason().strip())
                .param("discontinued", command.discontinuationReason() == null ? null : command.discontinuationReason().name(),
                        Types.VARCHAR)
                .param("actor", actor).query(History.class).single();
        db.sql("""
                UPDATE patients SET status = :status, updated_at = CURRENT_TIMESTAMP, updated_by_user_id = :actor
                WHERE patient_id = :id
                """).param("status", command.status().name()).param("actor", actor).param("id", id).update();
        audit.record("PATIENT_STATUS_CHANGED", "PATIENT_STATUS_HISTORY", history.id(), id, actor);
        return history;
    }

    static void validate(String previous, Change command) {
        if (Status.DECEASED.name().equals(previous)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Changing a deceased status requires an approved correction");
        }
        if (command.status().name().equals(previous)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Patient already has this status");
        }
        if (previous != null && command.status() == Status.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reactivation requires the approved review and Scheduling workflow");
        }
        if ((command.status() == Status.DIALYSIS_DISCONTINUED) != (command.discontinuationReason() != null)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "A discontinuation reason is required only for DIALYSIS_DISCONTINUED");
        }
    }

    StatusView read(UUID patient, UUID actor) {
        var result = patients.state(patient, false);
        audit.record("PATIENT_STATUS_READ", "PATIENT", patient, patient, actor);
        return new StatusView(patient, result.status());
    }

    /** Unknown identifiers are left out. Each disclosed status is audited, in one transaction. */
    @Transactional
    List<StatusView> readAll(List<UUID> ids, UUID actor) {
        var result = db.sql("SELECT patient_id, status FROM patients WHERE patient_id IN (:ids)")
                .param("ids", ids.stream().distinct().toList())
                .query((row, index) -> new StatusView(row.getObject("patient_id", UUID.class), row.getString("status")))
                .list();
        result.forEach(view -> audit.record("PATIENT_STATUS_READ", "PATIENT", view.patientId(), view.patientId(), actor));
        return result;
    }

    List<History> history(UUID patient, UUID actor, int limit, int offset) {
        patients.state(patient, false);
        var rows = db.sql("""
                SELECT * FROM patient_status_history WHERE patient_id = :patient
                ORDER BY changed_at DESC, id LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(History.class).list();
        audit.record("PATIENT_STATUS_HISTORY_READ", "PATIENT", patient, patient, actor);
        return rows;
    }

    enum Status { ACTIVE, TEMPORARILY_INACTIVE, TRANSFERRED, DIALYSIS_DISCONTINUED, DECEASED }
    enum Discontinuation { KIDNEY_TRANSPLANTATION, RECOVERY, ANOTHER_MODALITY, OTHER }
    record Change(@NotNull Status status, @NotBlank @Size(max = 1000) String reason, Discontinuation discontinuationReason) {}
    record StatusView(UUID patientId, String status) {}
    record History(UUID id, UUID patientId, String previousStatus, String newStatus, String reason,
                   String discontinuationReason, UUID changedByUserId, OffsetDateTime changedAt) {}
}
