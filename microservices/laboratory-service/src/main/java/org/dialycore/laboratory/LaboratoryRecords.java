package org.dialycore.laboratory;

import static org.dialycore.laboratory.LaboratoryAudit.Action.*;

import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class LaboratoryRecords {
    private final JdbcClient db;
    private final LaboratoryAudit audit;

    LaboratoryRecords(JdbcClient db, LaboratoryAudit audit) {
        this.db = db;
        this.audit = audit;
    }

    @Transactional
    LabInvestigation create(LabInvestigation.Create input, UUID actor, UUID key, UUID correlation) {
        var created = db.sql("""
                INSERT INTO lab_investigation (investigation_id, patient_id, test_code, test_name, specimen,
                    collected_at, laboratory_name, created_by_user_id, request_key)
                VALUES (:id, :patient, :code, :name, :specimen, :collected, :lab, :actor, :key)
                ON CONFLICT (created_by_user_id, request_key) DO NOTHING RETURNING *
                """).param("id", UUID.randomUUID()).param("patient", input.patientId()).param("code", input.testCode())
                .param("name", input.testName()).param("specimen", input.specimen()).param("collected", input.collectedAt())
                .param("lab", input.laboratoryName()).param("actor", actor).param("key", key)
                .query(LabInvestigation.class).optional();
        if (created.isPresent()) {
            var item = created.get();
            audit.record(INVESTIGATION_CREATED, item.patientId(), actor, item.investigationId(), correlation);
            return item;
        }
        var existing = db.sql("SELECT * FROM lab_investigation WHERE created_by_user_id = :actor AND request_key = :key")
                .param("actor", actor).param("key", key).query(LabInvestigation.class).single();
        if (!existing.matches(input)) throw reusedKey();
        audit.record(INVESTIGATION_READ, existing.patientId(), actor, existing.investigationId(), correlation);
        return existing;
    }

    @Transactional
    LabResult record(UUID investigationId, UUID base, LabResult.Value input, String reason,
                     UUID actor, UUID key, UUID correlation) {
        // The investigation row serializes version allocation even before the first result exists.
        var investigation = db.sql("SELECT * FROM lab_investigation WHERE investigation_id = :id FOR UPDATE")
                .param("id", investigationId).query(LabInvestigation.class).optional().orElseThrow(LaboratoryRecords::missingInvestigation);
        int expected = base == null ? 0 : result(investigationId, base).versionNumber();
        var replay = db.sql("""
                SELECT * FROM lab_result_version
                WHERE investigation_id = :id AND recorded_by_user_id = :actor AND request_key = :key
                """).param("id", investigationId).param("actor", actor).param("key", key).query(LabResult.class).optional();
        if (replay.isPresent()) {
            var prior = replay.get();
            if (prior.versionNumber() != expected + 1 || !prior.matches(input, reason)) throw reusedKey();
            audit.record(RESULT_READ, investigation.patientId(), actor, prior.versionId(), correlation);
            return prior;
        }
        int current = db.sql("""
                SELECT coalesce(max(version_number), 0) FROM lab_result_version WHERE investigation_id = :id
                """).param("id", investigationId).query(Integer.class).single();
        if (expected != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Result version changed. Use the current result for correction");
        }
        var entry = db.sql("""
                INSERT INTO lab_result_version (version_id, investigation_id, version_number, numeric_result,
                    qualitative_result, unit, result_status, reported_at, correction_reason, recorded_by_user_id, request_key)
                VALUES (:id, :investigation, :number, :numeric, :qualitative, :unit, :status, :reported, :reason, :actor, :key)
                RETURNING *
                """).param("id", UUID.randomUUID()).param("investigation", investigationId).param("number", current + 1)
                .param("numeric", input.numericResult(), Types.NUMERIC).param("qualitative", input.qualitativeResult(), Types.VARCHAR)
                .param("unit", input.unit(), Types.VARCHAR).param("status", input.resultStatus()).param("reported", input.reportedAt())
                .param("reason", reason, Types.VARCHAR).param("actor", actor).param("key", key).query(LabResult.class).single();
        audit.record(base == null ? RESULT_RECORDED : RESULT_CORRECTED, investigation.patientId(), actor, entry.versionId(), correlation);
        return entry;
    }

    LabInvestigation investigation(UUID id) {
        return db.sql("SELECT * FROM lab_investigation WHERE investigation_id = :id").param("id", id)
                .query(LabInvestigation.class).optional().orElseThrow(LaboratoryRecords::missingInvestigation);
    }

    LabInvestigation readInvestigation(UUID id, UUID actor, UUID correlation) {
        var item = investigation(id);
        audit.record(INVESTIGATION_READ, item.patientId(), actor, id, correlation);
        return item;
    }

    List<LabInvestigation> investigations(UUID patient, int limit, int offset, UUID actor, UUID correlation) {
        var entries = db.sql("""
                SELECT * FROM lab_investigation WHERE patient_id = :patient
                ORDER BY collected_at DESC, investigation_id LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset)
                .query(LabInvestigation.class).list();
        audit.record(INVESTIGATIONS_READ, patient, actor, null, correlation);
        return entries;
    }

    LabResult readResult(UUID investigationId, UUID id, UUID actor, UUID correlation) {
        var investigation = investigation(investigationId);
        var item = result(investigationId, id);
        audit.record(RESULT_READ, investigation.patientId(), actor, id, correlation);
        return item;
    }

    List<LabResult> results(UUID investigationId, int limit, int offset, UUID actor, UUID correlation) {
        var investigation = investigation(investigationId);
        var entries = db.sql("""
                SELECT * FROM lab_result_version WHERE investigation_id = :id
                ORDER BY version_number DESC LIMIT :limit OFFSET :offset
                """).param("id", investigationId).param("limit", limit).param("offset", offset)
                .query(LabResult.class).list();
        audit.record(RESULTS_READ, investigation.patientId(), actor, investigationId, correlation);
        return entries;
    }

    private LabResult result(UUID investigation, UUID id) {
        return db.sql("SELECT * FROM lab_result_version WHERE investigation_id = :investigation AND version_id = :id")
                .param("investigation", investigation).param("id", id).query(LabResult.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Laboratory result not found"));
    }

    private static ResponseStatusException missingInvestigation() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Laboratory investigation not found");
    }

    private static ResponseStatusException reusedKey() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data");
    }
}
