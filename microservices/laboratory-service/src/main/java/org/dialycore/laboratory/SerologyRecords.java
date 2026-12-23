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
class SerologyRecords {
    private final JdbcClient db;
    private final LaboratoryAudit audit;

    SerologyRecords(JdbcClient db, LaboratoryAudit audit) {
        this.db = db;
        this.audit = audit;
    }

    @Transactional
    ViralSerology create(ViralSerology.Create input, UUID actor, UUID key, UUID correlation) {
        var created = db.sql("""
                INSERT INTO viral_serology (serology_id, patient_id, test_marker,
                    collected_at, laboratory_name, created_by_user_id, request_key)
                VALUES (:id, :patient, :marker, :collected, :lab, :actor, :key)
                ON CONFLICT (created_by_user_id, request_key) DO NOTHING RETURNING *
                """).param("id", UUID.randomUUID()).param("patient", input.patientId())
                .param("marker", input.testMarker()).param("collected", input.collectedAt())
                .param("lab", input.laboratoryName()).param("actor", actor).param("key", key)
                .query(ViralSerology.class).optional();
        if (created.isPresent()) {
            var item = created.get();
            audit.record(SEROLOGY_CREATED, item.patientId(), actor, item.serologyId(), correlation);
            return item;
        }
        var existing = db.sql("SELECT * FROM viral_serology WHERE created_by_user_id = :actor AND request_key = :key")
                .param("actor", actor).param("key", key).query(ViralSerology.class).single();
        if (!existing.matches(input)) throw reusedKey();
        audit.record(SEROLOGY_READ, existing.patientId(), actor, existing.serologyId(), correlation);
        return existing;
    }

    @Transactional
    SerologyResult record(UUID serologyId, UUID base, SerologyResult.Value input, String reason,
                     UUID actor, UUID key, UUID correlation) {
        // The serology row serializes version allocation even before the first result exists.
        var serology = db.sql("SELECT * FROM viral_serology WHERE serology_id = :id FOR UPDATE")
                .param("id", serologyId).query(ViralSerology.class).optional().orElseThrow(SerologyRecords::missingSerology);
        int expected = base == null ? 0 : result(serologyId, base).versionNumber();
        var replay = db.sql("""
                SELECT * FROM serology_result_version
                WHERE serology_id = :id AND recorded_by_user_id = :actor AND request_key = :key
                """).param("id", serologyId).param("actor", actor).param("key", key).query(SerologyResult.class).optional();
        if (replay.isPresent()) {
            var prior = replay.get();
            if (prior.versionNumber() != expected + 1 || !prior.matches(input, reason)) throw reusedKey();
            audit.record(SEROLOGY_RESULT_READ, serology.patientId(), actor, prior.versionId(), correlation);
            return prior;
        }
        int current = db.sql("""
                SELECT coalesce(max(version_number), 0) FROM serology_result_version WHERE serology_id = :id
                """).param("id", serologyId).query(Integer.class).single();
        if (expected != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Result version changed. Use the current result for correction");
        }
        var entry = db.sql("""
                INSERT INTO serology_result_version (version_id, serology_id, version_number, result,
                    reported_at, correction_reason, recorded_by_user_id, request_key)
                VALUES (:id, :serology, :number, :result, :reported, :reason, :actor, :key)
                RETURNING *
                """).param("id", UUID.randomUUID()).param("serology", serologyId).param("number", current + 1)
                .param("result", input.result()).param("reported", input.reportedAt())
                .param("reason", reason, Types.VARCHAR).param("actor", actor).param("key", key).query(SerologyResult.class).single();
        audit.record(base == null ? SEROLOGY_RESULT_RECORDED : SEROLOGY_RESULT_CORRECTED, serology.patientId(), actor, entry.versionId(), correlation);
        return entry;
    }

    ViralSerology serology(UUID id) {
        return db.sql("SELECT * FROM viral_serology WHERE serology_id = :id").param("id", id)
                .query(ViralSerology.class).optional().orElseThrow(SerologyRecords::missingSerology);
    }

    ViralSerology readSerology(UUID id, UUID actor, UUID correlation) {
        var item = serology(id);
        audit.record(SEROLOGY_READ, item.patientId(), actor, id, correlation);
        return item;
    }

    List<ViralSerology> serologies(UUID patient, int limit, int offset, UUID actor, UUID correlation) {
        var entries = db.sql("""
                SELECT * FROM viral_serology WHERE patient_id = :patient
                ORDER BY collected_at DESC, serology_id LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset)
                .query(ViralSerology.class).list();
        audit.record(SEROLOGIES_READ, patient, actor, null, correlation);
        return entries;
    }

    SerologyResult readResult(UUID serologyId, UUID id, UUID actor, UUID correlation) {
        var serology = serology(serologyId);
        var item = result(serologyId, id);
        audit.record(SEROLOGY_RESULT_READ, serology.patientId(), actor, id, correlation);
        return item;
    }

    List<SerologyResult> results(UUID serologyId, int limit, int offset, UUID actor, UUID correlation) {
        var serology = serology(serologyId);
        var entries = db.sql("""
                SELECT * FROM serology_result_version WHERE serology_id = :id
                ORDER BY version_number DESC LIMIT :limit OFFSET :offset
                """).param("id", serologyId).param("limit", limit).param("offset", offset)
                .query(SerologyResult.class).list();
        audit.record(SEROLOGY_RESULTS_READ, serology.patientId(), actor, serologyId, correlation);
        return entries;
    }

    private SerologyResult result(UUID serology, UUID id) {
        return db.sql("SELECT * FROM serology_result_version WHERE serology_id = :serology AND version_id = :id")
                .param("serology", serology).param("id", id).query(SerologyResult.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Serology result not found"));
    }

    private static ResponseStatusException missingSerology() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Viral serology record not found");
    }

    private static ResponseStatusException reusedKey() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data");
    }
}
