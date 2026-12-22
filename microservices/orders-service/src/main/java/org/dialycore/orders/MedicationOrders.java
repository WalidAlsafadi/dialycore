package org.dialycore.orders;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
class MedicationOrders {
    private static final RowMapper<Course> COURSE = (row, index) -> new Course(
            row.getObject("order_id", UUID.class), row.getObject("patient_id", UUID.class),
            row.getObject("variant_id", UUID.class), row.getString("drug_name_snapshot"), row.getString("brand_name_snapshot"),
            row.getBigDecimal("strength_value_snapshot"), row.getString("strength_unit_snapshot"), row.getString("dosage_form_snapshot"),
            row.getBigDecimal("prescribed_dose"), row.getString("dose_unit"), row.getBigDecimal("units_per_dose"),
            row.getString("administration_route"), row.getString("frequency"), row.getObject("number_of_doses", Integer.class),
            row.getBigDecimal("quantity"), row.getObject("date_prescribed", LocalDate.class),
            row.getObject("duration_days", Integer.class), row.getString("course_status"), row.getString("discontinuation_reason"),
            row.getObject("discontinued_by_user_id", UUID.class), row.getObject("discontinued_at", OffsetDateTime.class),
            row.getString("notes"), row.getObject("prescribed_by_user_id", UUID.class),
            row.getObject("created_at", OffsetDateTime.class), row.getObject("updated_at", OffsetDateTime.class));
    private static final RowMapper<Link> LINK = (row, index) -> new Link(
            row.getObject("substitution_id", UUID.class), row.getObject("original_order_id", UUID.class),
            row.getObject("replacement_order_id", UUID.class), row.getString("reason"),
            row.getObject("authorized_by_user_id", UUID.class), row.getObject("authorized_at", OffsetDateTime.class));

    private final JdbcClient db;
    private final MedicationCatalog catalog;
    private final OrderWrites writes;

    MedicationOrders(JdbcClient db, MedicationCatalog catalog, OrderWrites writes) {
        this.db = db;
        this.catalog = catalog;
        this.writes = writes;
    }

    @Transactional
    Course prescribe(Input input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("MEDICATION_PRESCRIBE", key, input, actor);
        if (!claim.created()) return get(claim.resourceId());
        var variant = catalog.lockActiveVariant(input.variantId());
        var order = db.sql("""
                INSERT INTO medication_order (order_id, patient_id, variant_id, drug_name_snapshot, brand_name_snapshot,
                    strength_value_snapshot, strength_unit_snapshot, dosage_form_snapshot, prescribed_dose, dose_unit,
                    units_per_dose, administration_route, frequency, number_of_doses, quantity, date_prescribed,
                    duration_days, notes, prescribed_by_user_id)
                VALUES (:id, :patient, :variant, :drug, :brand, :strength, :strengthUnit, :form, :dose, :doseUnit,
                    :units, :route, :frequency, :doses, :quantity, :date, :duration, :notes, :actor)
                RETURNING *
                """).param("id", claim.resourceId()).param("patient", input.patientId()).param("variant", variant.variantId())
                .param("drug", variant.genericName()).param("brand", variant.brandName(), Types.VARCHAR)
                .param("strength", variant.strengthValue()).param("strengthUnit", variant.strengthUnit()).param("form", variant.dosageForm())
                .param("dose", input.prescribedDose()).param("doseUnit", input.doseUnit().strip())
                .param("units", input.unitsPerDose(), Types.NUMERIC).param("route", input.administrationRoute().strip())
                .param("frequency", input.frequency().strip()).param("doses", input.numberOfDoses(), Types.INTEGER)
                .param("quantity", input.quantity(), Types.NUMERIC).param("date", input.datePrescribed())
                .param("duration", input.durationDays(), Types.INTEGER).param("notes", input.notes(), Types.VARCHAR)
                .param("actor", OrderWrites.actorId(actor)).query(COURSE).single();
        writes.audit("MEDICATION_PRESCRIBED", "MEDICATION_ORDER", order.orderId(), order.patientId(), actor, key);
        return order;
    }

    Course get(UUID id) {
        return db.sql("SELECT * FROM medication_order WHERE order_id = :id").param("id", id).query(COURSE).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Medication order not found"));
    }

    List<Course> byPatient(UUID patient, int limit, int offset) {
        return db.sql("""
                SELECT * FROM medication_order WHERE patient_id = :patient
                ORDER BY date_prescribed DESC, order_id LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(COURSE).list();
    }

    @Transactional
    Course discontinue(UUID id, String reason, JwtAuthenticationToken actor) {
        var updated = db.sql("""
                UPDATE medication_order SET course_status = 'DISCONTINUED', discontinuation_reason = :reason,
                    discontinued_by_user_id = :actor, discontinued_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE order_id = :id AND course_status = 'PRESCRIBED' RETURNING *
                """).param("id", id).param("reason", reason.strip()).param("actor", OrderWrites.actorId(actor))
                .query(COURSE).optional();
        if (updated.isEmpty()) {
            var current = get(id);
            if (reason.strip().equals(current.discontinuationReason())) return current;
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Medication order was already discontinued");
        }
        var order = updated.get();
        writes.audit("MEDICATION_DISCONTINUED", "MEDICATION_ORDER", id, order.patientId(), actor, UUID.randomUUID());
        return order;
    }

    @Transactional
    Link substitute(UUID originalId, Substitute input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("MEDICATION_SUBSTITUTE", key, new SubstitutionRequest(originalId, input), actor);
        if (!claim.created()) {
            return db.sql("SELECT * FROM medication_substitution WHERE substitution_id = :id")
                    .param("id", claim.resourceId()).query(LINK).single();
        }
        var original = get(originalId);
        var replacement = get(input.replacementOrderId());
        if (originalId.equals(replacement.orderId()) || !original.patientId().equals(replacement.patientId())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "Substitution requires two separate orders for the same patient");
        }
        var link = db.sql("""
                INSERT INTO medication_substitution
                    (substitution_id, original_order_id, replacement_order_id, reason, authorized_by_user_id)
                VALUES (:id, :original, :replacement, :reason, :actor) ON CONFLICT DO NOTHING RETURNING *
                """).param("id", claim.resourceId()).param("original", originalId).param("replacement", replacement.orderId())
                .param("reason", input.reason().strip()).param("actor", OrderWrites.actorId(actor))
                .query(LINK).optional().orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.CONFLICT, "This substitution is already recorded"));
        writes.audit("MEDICATION_SUBSTITUTION_AUTHORIZED", "MEDICATION_SUBSTITUTION",
                link.substitutionId(), original.patientId(), actor, key);
        return link;
    }

    List<Link> substitutions(UUID originalId) {
        get(originalId);
        return db.sql("""
                SELECT * FROM medication_substitution WHERE original_order_id = :id
                ORDER BY authorized_at, substitution_id
                """).param("id", originalId).query(LINK).list();
    }

    record Input(@NotNull UUID patientId, @NotNull UUID variantId, @NotNull @Positive BigDecimal prescribedDose,
                 @NotBlank @Size(max = 40) String doseUnit, @Positive BigDecimal unitsPerDose,
                 @NotBlank @Size(max = 80) String administrationRoute, @NotBlank @Size(max = 160) String frequency,
                 @Positive Integer numberOfDoses, @Positive BigDecimal quantity, @NotNull LocalDate datePrescribed,
                 @Positive Integer durationDays, @Size(max = 4000) String notes) {}
    record Stop(@NotBlank @Size(max = 500) String reason) {}
    record Substitute(@NotNull UUID replacementOrderId, @NotBlank @Size(max = 500) String reason) {}
    private record SubstitutionRequest(UUID originalId, Substitute input) {}
    record Link(UUID substitutionId, UUID originalOrderId, UUID replacementOrderId, String reason,
                UUID authorizedByUserId, OffsetDateTime authorizedAt) {}
    record Course(UUID orderId, UUID patientId, UUID variantId, String drugNameSnapshot, String brandNameSnapshot,
                  BigDecimal strengthValueSnapshot, String strengthUnitSnapshot, String dosageFormSnapshot,
                  BigDecimal prescribedDose, String doseUnit, BigDecimal unitsPerDose, String administrationRoute,
                  String frequency, Integer numberOfDoses, BigDecimal quantity, LocalDate datePrescribed,
                  Integer durationDays, String courseStatus, String discontinuationReason, UUID discontinuedByUserId,
                  OffsetDateTime discontinuedAt, String notes, UUID prescribedByUserId, OffsetDateTime createdAt,
                  OffsetDateTime updatedAt) {}
}
