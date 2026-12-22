package org.dialycore.orders;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.List;
import java.util.UUID;

@Service
class MedicationCatalog {
    static final RowMapper<Medication> MEDICATION = (row, index) -> new Medication(
            row.getObject("medication_id", UUID.class), row.getString("generic_name"),
            row.getString("description"), row.getBoolean("is_active"));

    static final RowMapper<Variant> VARIANT = (row, index) -> new Variant(row.getObject("variant_id", UUID.class),
            row.getObject("medication_id", UUID.class), row.getString("generic_name"), row.getString("brand_name"),
            row.getBigDecimal("strength_value"), row.getString("strength_unit"), row.getString("dosage_form"),
            row.getBoolean("is_active"));

    private final JdbcClient db;
    private final OrderWrites writes;

    MedicationCatalog(JdbcClient db, OrderWrites writes) {
        this.db = db;
        this.writes = writes;
    }

    @Transactional
    Medication submit(MedicationInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("MEDICATION_SUBMIT", key, input, actor);
        if (!claim.created()) return medication(claim.resourceId());
        try {
            db.sql("""
                    INSERT INTO medication (medication_id, generic_name, description)
                    VALUES (:id, :name, :description)
                    """).param("id", claim.resourceId()).param("name", input.genericName().strip())
                    .param("description", input.description(), Types.VARCHAR).update();
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Medication already exists");
        }
        writes.audit("MEDICATION_SUBMITTED", "MEDICATION", claim.resourceId(), null, actor, key);
        return medication(claim.resourceId());
    }

    @Transactional
    Variant submitVariant(UUID parent, VariantInput input, UUID key, JwtAuthenticationToken actor) {
        var claim = writes.claim("VARIANT_SUBMIT", key, new VariantSubmission(parent, input), actor);
        if (!claim.created()) return variant(claim.resourceId());
        medication(parent);
        try {
            db.sql("""
                    INSERT INTO medication_variant (variant_id, medication_id, brand_name, strength_value, strength_unit, dosage_form)
                    VALUES (:id, :parent, nullif(:brand, ''), :value, :unit, :form)
                    """).param("id", claim.resourceId()).param("parent", parent)
                    .param("brand", input.brandName() == null ? "" : input.brandName().strip())
                    .param("value", input.strengthValue()).param("unit", input.strengthUnit().strip())
                    .param("form", input.dosageForm().strip()).update();
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Medication variant already exists");
        }
        writes.audit("MEDICATION_VARIANT_SUBMITTED", "MEDICATION_VARIANT", claim.resourceId(), null, actor, key);
        return variant(claim.resourceId());
    }

    List<Medication> medications(String search, boolean pending, int limit) {
        return db.sql("""
                SELECT m.* FROM medication m
                WHERE (:pending OR m.is_active)
                  AND strpos(lower(m.generic_name), lower(:search)) > 0
                ORDER BY m.generic_name, m.medication_id LIMIT :limit
                """).param("search", search.strip()).param("pending", pending).param("limit", limit)
                .query(MEDICATION).list();
    }

    List<Variant> variants(String search, boolean pending, int limit) {
        return db.sql("""
                SELECT v.*, m.generic_name FROM medication_variant v JOIN medication m USING (medication_id)
                WHERE (:pending OR (m.is_active AND v.is_active))
                  AND strpos(lower(concat_ws(' ', m.generic_name, v.brand_name,
                      trim_scale(v.strength_value)::text, v.strength_unit, v.dosage_form)), lower(:search)) > 0
                ORDER BY m.generic_name, v.strength_value, v.variant_id LIMIT :limit
                """).param("search", search.strip()).param("pending", pending).param("limit", limit)
                .query(VARIANT).list();
    }

    @Transactional
    Medication setMedicationActive(UUID id, boolean active, JwtAuthenticationToken actor) {
        medication(id);
        int changed = db.sql("""
                UPDATE medication SET is_active = :active WHERE medication_id = :id AND is_active <> :active
                """).param("active", active).param("id", id).update();
        if (changed == 1) writes.audit(active ? "MEDICATION_ACTIVATED" : "MEDICATION_DEACTIVATED",
                "MEDICATION", id, null, actor, UUID.randomUUID());
        return medication(id);
    }

    @Transactional
    Variant setVariantActive(UUID id, boolean active, JwtAuthenticationToken actor) {
        var current = variant(id);
        boolean parentActive = db.sql("SELECT is_active FROM medication WHERE medication_id = :id FOR SHARE")
                .param("id", current.medicationId()).query(Boolean.class).single();
        if (active && !parentActive) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Activate the parent medication first");
        }
        int changed = db.sql("""
                UPDATE medication_variant SET is_active = :active WHERE variant_id = :id AND is_active <> :active
                """).param("active", active).param("id", id).update();
        if (changed == 1) writes.audit(active ? "VARIANT_ACTIVATED" : "VARIANT_DEACTIVATED",
                "MEDICATION_VARIANT", id, null, actor, UUID.randomUUID());
        return variant(id);
    }

    Variant lockActiveVariant(UUID id) {
        return db.sql("""
                SELECT v.*, m.generic_name FROM medication_variant v JOIN medication m USING (medication_id)
                WHERE variant_id = :id AND v.is_active AND m.is_active FOR SHARE OF m, v
                """).param("id", id).query(VARIANT).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                        "An active medication variant is required"));
    }

    private Medication medication(UUID id) {
        return db.sql("SELECT * FROM medication WHERE medication_id = :id").param("id", id).query(MEDICATION)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Medication not found"));
    }

    private Variant variant(UUID id) {
        return db.sql("""
                SELECT v.*, m.generic_name FROM medication_variant v JOIN medication m USING (medication_id)
                WHERE variant_id = :id
                """).param("id", id).query(VARIANT)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Medication variant not found"));
    }

    record Medication(UUID medicationId, String genericName, String description, boolean active) {}
    record Variant(UUID variantId, UUID medicationId, String genericName, String brandName,
                   BigDecimal strengthValue, String strengthUnit, String dosageForm, boolean active) {}
    record MedicationInput(@NotBlank @Size(max = 160) String genericName, @Size(max = 1000) String description) {}
    record VariantInput(@Size(max = 160) String brandName, @NotNull @Positive BigDecimal strengthValue,
                        @NotBlank @Size(max = 40) String strengthUnit, @NotBlank @Size(max = 80) String dosageForm) {}
    private record VariantSubmission(UUID medicationId, VariantInput input) {}
}
