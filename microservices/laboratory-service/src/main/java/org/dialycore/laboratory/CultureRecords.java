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
class CultureRecords {
    private final JdbcClient db;
    private final LaboratoryAudit audit;

    CultureRecords(JdbcClient db, LaboratoryAudit audit) {
        this.db = db;
        this.audit = audit;
    }

    @Transactional
    Culture create(Culture.Create input, UUID actor, UUID key, UUID correlation) {
        var inserted = db.sql("""
                INSERT INTO culture (culture_id, patient_id, session_id, specimen, collected_at, laboratory_name,
                    created_by_user_id, request_key)
                VALUES (:id, :patient, :session, :specimen, :collected, :lab, :actor, :key)
                ON CONFLICT (created_by_user_id, request_key) DO NOTHING RETURNING *
                """).param("id", UUID.randomUUID()).param("patient", input.patientId())
                .param("session", input.sessionId(), Types.OTHER).param("specimen", input.specimen())
                .param("collected", input.collectedAt()).param("lab", input.laboratoryName())
                .param("actor", actor).param("key", key).query(Culture.class).optional();
        if (inserted.isPresent()) {
            var item = inserted.get();
            audit.record(CULTURE_CREATED, item.patientId(), actor, item.cultureId(), correlation);
            return item;
        }
        var existing = db.sql("SELECT * FROM culture WHERE created_by_user_id = :actor AND request_key = :key")
                .param("actor", actor).param("key", key).query(Culture.class).single();
        if (!existing.matches(input)) throw reusedKey();
        audit.record(CULTURE_READ, existing.patientId(), actor, existing.cultureId(), correlation);
        return existing;
    }

    @Transactional
    CultureReport.Detail record(UUID cultureId, UUID base, CultureReport.Value input, String reason,
                                UUID actor, UUID key, UUID correlation) {
        var culture = db.sql("SELECT * FROM culture WHERE culture_id = :id FOR UPDATE")
                .param("id", cultureId).query(Culture.class).optional().orElseThrow(CultureRecords::missingCulture);
        int expected = base == null ? 0 : report(cultureId, base).versionNumber();
        var replay = db.sql("""
                SELECT * FROM culture_report_version WHERE culture_id = :id AND recorded_by_user_id = :actor AND request_key = :key
                """).param("id", cultureId).param("actor", actor).param("key", key).query(CultureReport.class).optional();
        if (replay.isPresent()) {
            var prior = detail(replay.get());
            if (prior.report().versionNumber() != expected + 1 || !prior.matches(input, reason)) throw reusedKey();
            audit.record(CULTURE_REPORT_READ, culture.patientId(), actor, prior.report().versionId(), correlation);
            return prior;
        }
        int current = db.sql("SELECT coalesce(max(version_number), 0) FROM culture_report_version WHERE culture_id = :id")
                .param("id", cultureId).query(Integer.class).single();
        if (expected != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report version changed. Use the current report for correction");
        }
        var entry = db.sql("""
                INSERT INTO culture_report_version (version_id, culture_id, version_number, report_status, culture_result,
                    organism, reported_at, correction_reason, recorded_by_user_id, request_key)
                VALUES (:id, :culture, :number, :status, :result, :organism, :reported, :reason, :actor, :key) RETURNING *
                """).param("id", UUID.randomUUID()).param("culture", cultureId).param("number", current + 1)
                .param("status", input.reportStatus()).param("result", input.cultureResult())
                .param("organism", input.organism(), Types.VARCHAR).param("reported", input.reportedAt())
                .param("reason", reason, Types.VARCHAR).param("actor", actor).param("key", key).query(CultureReport.class).single();
        storeSusceptibilities(entry.versionId(), input.susceptibilities());
        audit.record(base == null ? CULTURE_REPORT_RECORDED : CULTURE_REPORT_CORRECTED,
                culture.patientId(), actor, entry.versionId(), correlation);
        return detail(entry);
    }

    private void storeSusceptibilities(UUID versionId, List<CultureSusceptibility.Value> values) {
        for (int index = 0; index < values.size(); index++) {
            var item = values.get(index);
            db.sql("""
                    INSERT INTO culture_susceptibility (susceptibility_id, report_version_id, antimicrobial_name,
                        interpretation, mic_value, entry_index)
                    VALUES (:id, :version, :antimicrobial, :interpretation, :mic, :index)
                    """).param("id", UUID.randomUUID()).param("version", versionId)
                    .param("antimicrobial", item.antimicrobialName()).param("interpretation", item.interpretation())
                    .param("mic", item.micValue(), Types.NUMERIC).param("index", index).update();
        }
    }

    Culture culture(UUID id) {
        return db.sql("SELECT * FROM culture WHERE culture_id = :id").param("id", id)
                .query(Culture.class).optional().orElseThrow(CultureRecords::missingCulture);
    }

    Culture readCulture(UUID id, UUID actor, UUID correlation) {
        var item = culture(id);
        audit.record(CULTURE_READ, item.patientId(), actor, id, correlation);
        return item;
    }

    List<Culture> cultures(UUID patient, int limit, int offset, UUID actor, UUID correlation) {
        var items = db.sql("""
                SELECT * FROM culture WHERE patient_id = :patient ORDER BY collected_at DESC, culture_id
                LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(Culture.class).list();
        audit.record(CULTURES_READ, patient, actor, null, correlation);
        return items;
    }

    CultureReport.Detail readReport(UUID cultureId, UUID versionId, UUID actor, UUID correlation) {
        var culture = culture(cultureId);
        var item = detail(report(cultureId, versionId));
        audit.record(CULTURE_REPORT_READ, culture.patientId(), actor, versionId, correlation);
        return item;
    }

    List<CultureReport> reports(UUID cultureId, int limit, int offset, UUID actor, UUID correlation) {
        var culture = culture(cultureId);
        var entries = db.sql("""
                SELECT * FROM culture_report_version WHERE culture_id = :id
                ORDER BY version_number DESC LIMIT :limit OFFSET :offset
                """).param("id", cultureId).param("limit", limit).param("offset", offset).query(CultureReport.class).list();
        audit.record(CULTURE_REPORTS_READ, culture.patientId(), actor, cultureId, correlation);
        return entries;
    }

    private CultureReport report(UUID culture, UUID version) {
        return db.sql("SELECT * FROM culture_report_version WHERE culture_id = :culture AND version_id = :version")
                .param("culture", culture).param("version", version).query(CultureReport.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Culture report not found"));
    }

    private CultureReport.Detail detail(CultureReport report) {
        var items = db.sql("SELECT * FROM culture_susceptibility WHERE report_version_id = :id ORDER BY entry_index")
                .param("id", report.versionId()).query(CultureSusceptibility.class).list();
        return new CultureReport.Detail(report, items);
    }

    private static ResponseStatusException missingCulture() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Culture not found");
    }

    private static ResponseStatusException reusedKey() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data");
    }
}
