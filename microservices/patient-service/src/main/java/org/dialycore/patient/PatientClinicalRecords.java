package org.dialycore.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
class PatientClinicalRecords {
    private final JdbcClient db;
    private final PatientRepository patients;
    private final PatientAudit audit;
    private final JsonMapper json;

    PatientClinicalRecords(JdbcClient db, PatientRepository patients, PatientAudit audit, JsonMapper json) {
        this.db = db;
        this.patients = patients;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    Condition addCondition(UUID patient, ConditionInput input, UUID actor, UUID key) {
        patients.state(patient, false);
        var claim = claim("CONDITION_CREATE", patient, actor, key, input);
        if (!claim.created()) return existing("medical_condition", claim.id(), Condition.class);
        var row = db.sql("""
                INSERT INTO medical_condition
                    (id, patient_id, condition_name, diagnosis_date, status, notes, created_by_user_id, updated_by_user_id)
                VALUES (:id, :patient, :name, :date, :status, :notes, :actor, :actor) RETURNING *
                """).param("id", claim.id()).param("patient", patient).param("name", input.conditionName().strip())
                .param("date", input.diagnosisDate(), Types.DATE).param("status", input.status().strip())
                .param("notes", input.notes(), Types.VARCHAR).param("actor", actor).query(Condition.class).single();
        audit.record("MEDICAL_CONDITION_RECORDED", "MEDICAL_CONDITION", row.id(), patient, actor);
        return row;
    }

    @Transactional
    Condition updateCondition(UUID patient, UUID id, ConditionUpdate input, UUID actor) {
        var row = db.sql("""
                UPDATE medical_condition SET status = :status,
                    updated_by_user_id = :actor, updated_at = CURRENT_TIMESTAMP
                WHERE patient_id = :patient AND id = :id RETURNING *
                """).param("patient", patient).param("id", id).param("status", input.status().strip())
                .param("actor", actor).query(Condition.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Medical condition not found"));
        audit.record("MEDICAL_CONDITION_UPDATED", "MEDICAL_CONDITION", row.id(), patient, actor);
        return row;
    }

    List<Condition> conditions(UUID patient, UUID actor, int limit, int offset) {
        return history("medical_condition", "MEDICAL_CONDITIONS_READ", Condition.class, patient, actor, limit, offset);
    }

    @Transactional
    Allergy addAllergy(UUID patient, AllergyInput input, UUID actor, UUID key) {
        patients.state(patient, true);
        var claim = claim("ALLERGY_CREATE", patient, actor, key, input);
        if (!claim.created()) return existing("allergy", claim.id(), Allergy.class);
        var row = db.sql("""
                INSERT INTO allergy (id, patient_id, substance, reaction, severity, notes, created_by_user_id, updated_by_user_id)
                VALUES (:id, :patient, :substance, :reaction, :severity, :notes, :actor, :actor) RETURNING *
                """).param("id", claim.id()).param("patient", patient).param("substance", input.substance().strip())
                .param("reaction", input.reaction().strip()).param("severity", input.severity().strip())
                .param("notes", input.notes(), Types.VARCHAR).param("actor", actor).query(Allergy.class).single();
        updateAllergySummary(patient, AllergyStatus.KNOWN_ALLERGIES, actor);
        audit.record("ALLERGY_RECORDED", "ALLERGY", row.id(), patient, actor);
        return row;
    }

    List<Allergy> allergies(UUID patient, UUID actor, int limit, int offset) {
        return history("allergy", "ALLERGIES_READ", Allergy.class, patient, actor, limit, offset);
    }

    AllergyView allergyStatus(UUID patient, UUID actor) {
        var state = patients.state(patient, false);
        audit.record("ALLERGY_STATUS_READ", "PATIENT", patient, patient, actor);
        return new AllergyView(patient, AllergyStatus.valueOf(state.allergyStatus()));
    }

    @Transactional
    AllergyView declareAllergyStatus(UUID patient, AllergyStatus requested, UUID actor) {
        var current = patients.state(patient, true);
        if (requested == AllergyStatus.KNOWN_ALLERGIES) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Record the known allergy first");
        }
        if (AllergyStatus.KNOWN_ALLERGIES.name().equals(current.allergyStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Recorded allergies require an approved correction workflow");
        }
        updateAllergySummary(patient, requested, actor);
        audit.record("ALLERGY_STATUS_DECLARED", "PATIENT", patient, patient, actor);
        return new AllergyView(patient, requested);
    }

    private void updateAllergySummary(UUID patient, AllergyStatus state, UUID actor) {
        db.sql("""
                UPDATE patients SET allergy_status = :status, updated_at = CURRENT_TIMESTAMP, updated_by_user_id = :actor
                WHERE patient_id = :id
                """).param("status", state.name()).param("actor", actor).param("id", patient).update();
    }

    @Transactional
    Surgery addSurgery(UUID patient, SurgeryInput input, UUID actor, UUID key) {
        patients.state(patient, false);
        var claim = claim("SURGERY_CREATE", patient, actor, key, input);
        if (!claim.created()) return existing("surgery_history", claim.id(), Surgery.class);
        var row = db.sql("""
                INSERT INTO surgery_history
                    (id, patient_id, procedure_name, procedure_date, hospital, notes, created_by_user_id, updated_by_user_id)
                VALUES (:id, :patient, :name, :date, :hospital, :notes, :actor, :actor) RETURNING *
                """).param("id", claim.id()).param("patient", patient).param("name", input.procedureName().strip())
                .param("date", input.procedureDate()).param("hospital", input.hospital(), Types.VARCHAR)
                .param("notes", input.notes(), Types.VARCHAR).param("actor", actor).query(Surgery.class).single();
        audit.record("SURGERY_RECORDED", "SURGERY_HISTORY", row.id(), patient, actor);
        return row;
    }

    List<Surgery> surgeries(UUID patient, UUID actor, int limit, int offset) {
        return history("surgery_history", "SURGERY_HISTORY_READ", Surgery.class, patient, actor, limit, offset);
    }

    Contact contact(UUID patient, UUID actor) {
        patients.state(patient, false);
        var row = db.sql("SELECT * FROM emergency_contact WHERE patient_id = :patient").param("patient", patient)
                .query(Contact.class).optional().orElseThrow(PatientClinicalRecords::missingContact);
        audit.record("EMERGENCY_CONTACT_READ", "EMERGENCY_CONTACT", row.id(), patient, actor);
        return row;
    }

    @Transactional
    Contact addContact(UUID patient, ContactInput input, UUID actor, UUID key) {
        patients.state(patient, false);
        var claim = claim("CONTACT_CREATE", patient, actor, key, input);
        if (!claim.created()) return existing("emergency_contact", claim.id(), Contact.class);
        var row = db.sql("""
                INSERT INTO emergency_contact
                    (id, patient_id, contact_name, relationship, phone_number, created_by_user_id, updated_by_user_id)
                VALUES (:id, :patient, :name, :relationship, :phone, :actor, :actor)
                ON CONFLICT (patient_id) DO NOTHING RETURNING *
                """).param("id", claim.id()).param("patient", patient).param("name", input.contactName().strip())
                .param("relationship", input.relationship().strip()).param("phone", input.phoneNumber().strip())
                .param("actor", actor).query(Contact.class).optional().orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.CONFLICT, "Patient already has an emergency contact"));
        audit.record("EMERGENCY_CONTACT_RECORDED", "EMERGENCY_CONTACT", row.id(), patient, actor);
        return row;
    }

    @Transactional
    Contact updateContact(UUID patient, ContactInput input, UUID actor) {
        var row = db.sql("""
                UPDATE emergency_contact SET contact_name = :name, relationship = :relationship, phone_number = :phone,
                    updated_by_user_id = :actor, updated_at = CURRENT_TIMESTAMP WHERE patient_id = :patient RETURNING *
                """).param("patient", patient).param("name", input.contactName().strip())
                .param("relationship", input.relationship().strip()).param("phone", input.phoneNumber().strip())
                .param("actor", actor).query(Contact.class).optional().orElseThrow(PatientClinicalRecords::missingContact);
        audit.record("EMERGENCY_CONTACT_UPDATED", "EMERGENCY_CONTACT", row.id(), patient, actor);
        return row;
    }

    private <T> List<T> history(String table, String action, Class<T> type, UUID patient, UUID actor, int limit, int offset) {
        patients.state(patient, false);
        // The table name comes only from the three fixed callers above.
        var rows = db.sql("SELECT * FROM " + table + """
                 WHERE patient_id = :patient ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(type).list();
        audit.record(action, "PATIENT", patient, patient, actor);
        return rows;
    }

    private Claim claim(String operation, UUID patient, UUID actor, UUID key, Object input) {
        UUID id = UUID.randomUUID();
        byte[] digest = requestDigest(input);
        int inserted = db.sql("""
                INSERT INTO patient_clinical_request (actor_id, operation, request_key, patient_id, request_digest, result_id)
                VALUES (:actor, :operation, :key, :patient, :digest, :id)
                ON CONFLICT DO NOTHING
                """).param("id", id).param("actor", actor).param("operation", operation)
                .param("key", key).param("patient", patient).param("digest", digest, Types.BINARY).update();
        if (inserted == 1) return new Claim(id, true);
        return db.sql("""
                SELECT result_id FROM patient_clinical_request
                WHERE actor_id = :actor AND operation = :operation AND request_key = :key AND patient_id = :patient
                    AND request_digest = :digest
                """).param("actor", actor).param("operation", operation).param("key", key)
                .param("patient", patient).param("digest", digest, Types.BINARY).query(UUID.class).optional()
                .map(existing -> new Claim(existing, false)).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data"));
    }

    private byte[] requestDigest(Object input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Request digest algorithm is unavailable", exception);
        }
    }

    private <T> T existing(String table, UUID id, Class<T> type) {
        return db.sql("SELECT * FROM " + table + " WHERE id = :id").param("id", id).query(type).single();
    }

    private record Claim(UUID id, boolean created) {}

    private static ResponseStatusException missingContact() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Emergency contact not found");
    }

    enum AllergyStatus { UNKNOWN, NO_KNOWN_ALLERGIES, KNOWN_ALLERGIES }
    record AllergyView(UUID patientId, AllergyStatus allergyStatus) {}
    record AllergyStatusInput(@NotNull AllergyStatus status) {}
    record ConditionInput(@NotBlank @Size(max = 160) String conditionName, @PastOrPresent LocalDate diagnosisDate,
                          @NotBlank @Size(max = 80) String status, @Size(max = 2000) String notes) {}
    record ConditionUpdate(@NotBlank @Size(max = 80) String status) {}
    record AllergyInput(@NotBlank @Size(max = 160) String substance, @NotBlank @Size(max = 160) String reaction,
                        @NotBlank @Size(max = 80) String severity, @Size(max = 2000) String notes) {}
    record SurgeryInput(@NotBlank @Size(max = 160) String procedureName, @NotNull @PastOrPresent LocalDate procedureDate,
                        @Size(max = 160) String hospital, @Size(max = 2000) String notes) {}
    record ContactInput(@NotBlank @Size(max = 160) String contactName, @NotBlank @Size(max = 80) String relationship,
                        @NotBlank @Size(max = 40) String phoneNumber) {}
    record Condition(UUID id, UUID patientId, String conditionName, LocalDate diagnosisDate, String status, String notes,
                     UUID createdByUserId, UUID updatedByUserId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
    record Allergy(UUID id, UUID patientId, String substance, String reaction, String severity, String notes,
                   UUID createdByUserId, UUID updatedByUserId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
    record Surgery(UUID id, UUID patientId, String procedureName, LocalDate procedureDate, String hospital, String notes,
                   UUID createdByUserId, UUID updatedByUserId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
    record Contact(UUID id, UUID patientId, String contactName, String relationship, String phoneNumber,
                   UUID createdByUserId, UUID updatedByUserId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}
