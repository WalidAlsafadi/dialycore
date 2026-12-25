package org.dialycore.orders;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.dialycore.orders.OrderWrites.actorId;

@Service
class PrescriptionOrders {
    private static final String VERSIONS = """
            SELECT v.*, p.patient_id
            FROM prescription_version v JOIN dialysis_prescription p USING (prescription_id)
            """;

    private static final RowMapper<Prescription> VERSION = (row, index) -> new Prescription(
            row.getObject("version_id", UUID.class), row.getObject("prescription_id", UUID.class),
            row.getObject("patient_id", UUID.class), row.getInt("version_number"),
            Prescription.Status.valueOf(row.getString("status")),
            new Prescription.Settings(row.getBigDecimal("dry_weight_kg"), row.getBigDecimal("ordered_duration_hours"),
                    row.getObject("frequency_per_week", Integer.class), row.getObject("blood_flow_ml_min", Integer.class),
                    row.getObject("dialysate_flow_ml_min", Integer.class), row.getString("dialyzer_type"),
                    row.getString("anticoagulation_plan"), row.getString("notes")),
            row.getObject("issued_by_user_id", UUID.class), row.getObject("issued_at", OffsetDateTime.class),
            row.getObject("created_at", OffsetDateTime.class));

    private static final RowMapper<Prescription.Acknowledgment> ACK = (row, index) -> new Prescription.Acknowledgment(
            row.getObject("acknowledgment_id", UUID.class), row.getObject("version_id", UUID.class),
            row.getObject("nurse_user_id", UUID.class), row.getObject("acknowledged_at", OffsetDateTime.class));

    private final JdbcClient db;
    private final OrderWrites writes;

    PrescriptionOrders(JdbcClient db, OrderWrites writes) {
        this.db = db;
        this.writes = writes;
    }

    @Transactional
    Prescription draft(Prescription.Draft body, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("PRESCRIPTION_DRAFT", key, body, actor);
        if (!claim.created()) return get(claim.resourceId());
        var parent = body.prescriptionId();
        if (parent == null) {
            parent = UUID.randomUUID();
            db.sql("""
                    INSERT INTO dialysis_prescription (prescription_id, patient_id, created_by_user_id)
                    VALUES (:parent, :patient, :actor)
                    """).param("parent", parent).param("patient", body.patientId())
                    .param("actor", actorId(actor)).update();
        } else if (!lockParent(parent).equals(body.patientId())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Prescription belongs to another patient");
        }

        int number = db.sql("""
                SELECT coalesce(max(version_number), 0) + 1 FROM prescription_version WHERE prescription_id = :parent
                """).param("parent", parent).query(Integer.class).single();
        var values = body.settings();
        db.sql("""
                INSERT INTO prescription_version (version_id, prescription_id, version_number, status,
                    dry_weight_kg, ordered_duration_hours, frequency_per_week, blood_flow_ml_min,
                    dialysate_flow_ml_min, dialyzer_type, anticoagulation_plan, notes)
                VALUES (:id, :parent, :number, 'DRAFT', :weight, :duration, :frequency, :bloodFlow,
                    :dialysateFlow, :dialyzer, :anticoagulation, :notes)
                """).param("id", claim.resourceId()).param("parent", parent).param("number", number)
                .param("weight", values.dryWeightKg(), Types.NUMERIC)
                .param("duration", values.orderedDurationHours(), Types.NUMERIC)
                .param("frequency", values.frequencyPerWeek(), Types.INTEGER)
                .param("bloodFlow", values.bloodFlowMlMin(), Types.INTEGER)
                .param("dialysateFlow", values.dialysateFlowMlMin(), Types.INTEGER)
                .param("dialyzer", values.dialyzerType(), Types.VARCHAR)
                .param("anticoagulation", values.anticoagulationPlan(), Types.VARCHAR)
                .param("notes", values.notes(), Types.VARCHAR).update();
        touch(parent);
        writes.audit("PRESCRIPTION_DRAFTED", "PRESCRIPTION_VERSION", claim.resourceId(), body.patientId(), actor, key);
        return get(claim.resourceId());
    }

    Prescription get(UUID id) {
        return db.sql(VERSIONS + " WHERE v.version_id = :id").param("id", id).query(VERSION).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription version not found"));
    }

    List<Prescription> byPatient(UUID patientId, boolean drafts, int limit, int offset) {
        return db.sql(VERSIONS + """
                WHERE p.patient_id = :patient AND (:drafts OR v.status <> 'DRAFT')
                ORDER BY v.created_at DESC, v.version_id LIMIT :limit OFFSET :offset
                """).param("patient", patientId).param("drafts", drafts).param("limit", limit).param("offset", offset)
                .query(VERSION).list();
    }

    @Transactional
    Prescription issue(UUID id, JwtAuthenticationToken actor, UUID correlation) {
        lockParent(get(id).prescriptionId());
        var version = get(id);
        if (version.status() == Prescription.Status.ISSUED) return version;
        if (version.status() != Prescription.Status.DRAFT || newerVersionWasIssued(version)) {
            throw wrongState();
        }
        var previous = db.sql("""
                UPDATE prescription_version SET status = 'SUPERSEDED'
                WHERE prescription_id = :parent AND status = 'ISSUED'
                RETURNING version_id
                """).param("parent", version.prescriptionId()).query(UUID.class).optional();
        db.sql("""
                UPDATE prescription_version SET status = 'ISSUED', issued_by_user_id = :actor,
                    issued_at = CURRENT_TIMESTAMP WHERE version_id = :id
                """).param("id", id).param("actor", actorId(actor)).update();
        touch(version.prescriptionId());
        previous.ifPresent(old -> writes.audit("PRESCRIPTION_SUPERSEDED", "PRESCRIPTION_VERSION",
                old, version.patientId(), actor, correlation));
        writes.audit("PRESCRIPTION_ISSUED", "PRESCRIPTION_VERSION", id, version.patientId(), actor, correlation);
        return get(id);
    }

    @Transactional
    Prescription discontinue(UUID id, JwtAuthenticationToken actor, UUID correlation) {
        lockParent(get(id).prescriptionId());
        var version = get(id);
        if (version.status() == Prescription.Status.DISCONTINUED) return version;
        if (version.status() != Prescription.Status.ISSUED) throw wrongState();
        db.sql("UPDATE prescription_version SET status = 'DISCONTINUED' WHERE version_id = :id")
                .param("id", id).update();
        touch(version.prescriptionId());
        writes.audit("PRESCRIPTION_DISCONTINUED", "PRESCRIPTION_VERSION", id, version.patientId(), actor, correlation);
        return get(id);
    }

    @Transactional
    Prescription.Acknowledgment acknowledge(UUID id, JwtAuthenticationToken actor, UUID correlation) {
        lockParent(get(id).prescriptionId());
        var version = get(id);
        var nurse = actorId(actor);
        var existing = db.sql("""
                SELECT * FROM prescription_acknowledgment WHERE version_id = :version AND nurse_user_id = :nurse
                """).param("version", id).param("nurse", nurse).query(ACK).optional();
        if (existing.isPresent()) return existing.get();
        if (version.status() != Prescription.Status.ISSUED) throw wrongState();
        var acknowledgment = db.sql("""
                INSERT INTO prescription_acknowledgment (acknowledgment_id, version_id, nurse_user_id)
                VALUES (:id, :version, :nurse) RETURNING *
                """).param("id", UUID.randomUUID()).param("version", id).param("nurse", nurse).query(ACK).single();
        writes.audit("PRESCRIPTION_ACKNOWLEDGED", "PRESCRIPTION_VERSION", id, version.patientId(), actor, correlation);
        return acknowledgment;
    }

    List<Prescription.Acknowledgment> acknowledgments(UUID versionId) {
        return db.sql("""
                SELECT * FROM prescription_acknowledgment WHERE version_id = :version
                ORDER BY acknowledged_at, acknowledgment_id
                """).param("version", versionId).query(ACK).list();
    }

    Prescription.Reference reference(UUID id, UUID staffId) {
        return db.sql("""
                SELECT v.*, p.patient_id,
                    EXISTS (SELECT 1 FROM prescription_acknowledgment
                            WHERE version_id = v.version_id AND nurse_user_id = :staff) AS acknowledged
                FROM prescription_version v JOIN dialysis_prescription p USING (prescription_id)
                WHERE v.version_id = :id
                """).param("id", id).param("staff", staffId).query((row, index) -> {
                    var version = VERSION.mapRow(row, index);
                    return new Prescription.Reference(id, version.patientId(), version.status(),
                            row.getBoolean("acknowledged"), version.settings());
                }).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription version not found"));
    }

    private UUID lockParent(UUID id) {
        return db.sql("SELECT patient_id FROM dialysis_prescription WHERE prescription_id = :id FOR UPDATE")
                .param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription not found"));
    }

    private boolean newerVersionWasIssued(Prescription version) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM prescription_version
                    WHERE prescription_id = :parent AND version_number > :number AND status <> 'DRAFT')
                """).param("parent", version.prescriptionId()).param("number", version.versionNumber())
                .query(Boolean.class).single();
    }

    private void touch(UUID id) {
        db.sql("UPDATE dialysis_prescription SET updated_at = CURRENT_TIMESTAMP WHERE prescription_id = :id")
                .param("id", id).update();
    }

    private static ResponseStatusException wrongState() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Prescription version cannot perform this transition");
    }
}
