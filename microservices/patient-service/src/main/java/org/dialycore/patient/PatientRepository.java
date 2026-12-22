package org.dialycore.patient;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class PatientRepository {
    private static final String COLUMNS = """
            patient_id, first_name, middle_name, last_name, date_of_birth, gender,
            hospital_patient_number, government_id, blood_group, created_at, updated_at
            """;

    private static final RowMapper<Patient> PATIENT = (row, index) -> new Patient(
            row.getObject("patient_id", UUID.class),
            row.getString("first_name"),
            row.getString("middle_name"),
            row.getString("last_name"),
            row.getObject("date_of_birth", LocalDate.class),
            Patient.Gender.valueOf(row.getString("gender")),
            row.getString("hospital_patient_number"),
            row.getString("government_id"),
            row.getString("blood_group"),
            row.getObject("created_at", OffsetDateTime.class),
            row.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;
    private final PatientAudit audit;

    PatientRepository(JdbcClient jdbc, PatientAudit audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    Patient insert(Patient.Create input, UUID actor) {
        var patient = jdbc.sql("""
                INSERT INTO patients (
                    patient_id, first_name, middle_name, last_name, date_of_birth, gender,
                    hospital_patient_number, government_id, blood_group, created_by_user_id, updated_by_user_id
                ) VALUES (
                    :id, :firstName, :middleName, :lastName, :dateOfBirth, :gender,
                    :hospitalNumber, :governmentId, :bloodGroup, :actor, :actor
                )
                RETURNING
                """ + COLUMNS)
                .param("id", UUID.randomUUID())
                .param("firstName", input.firstName().strip())
                .param("middleName", input.middleName() == null ? null : input.middleName().strip(), Types.VARCHAR)
                .param("lastName", input.lastName().strip())
                .param("dateOfBirth", input.dateOfBirth())
                .param("gender", input.gender().name())
                .param("hospitalNumber", input.hospitalPatientNumber())
                .param("governmentId", input.governmentId())
                .param("bloodGroup", input.bloodGroup(), Types.VARCHAR)
                .param("actor", actor, Types.OTHER)
                .query(PATIENT).single();
        if (actor != null) audit.record("PATIENT_REGISTERED", "PATIENT", patient.patientId(), patient.patientId(), actor);
        return patient;
    }

    PatientState state(UUID patient, boolean lock) {
        return jdbc.sql("SELECT patient_id, status, allergy_status FROM patients WHERE patient_id = :id"
                + (lock ? " FOR UPDATE" : ""))
                .param("id", patient).query(PatientState.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
    }

    record PatientState(UUID patientId, String status, String allergyStatus) {}

    Optional<Patient> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM patients WHERE patient_id = :id")
                .param("id", id).query(PATIENT).optional();
    }

    Optional<Patient.Reference> findReference(UUID id) {
        return jdbc.sql("SELECT patient_id, hospital_patient_number, status FROM patients WHERE patient_id = :id")
                .param("id", id)
                .query((row, index) -> new Patient.Reference(
                        row.getObject("patient_id", UUID.class), row.getString("hospital_patient_number"),
                        row.getString("status")))
                .optional();
    }

    List<Patient> search(String search, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM patients
                 WHERE strpos(lower(concat_ws(' ', first_name, middle_name, last_name)), lower(:search)) > 0
                    OR hospital_patient_number = upper(:search)
                    OR government_id = upper(:search)
                    OR :search = ''
                 ORDER BY created_at DESC, patient_id
                 LIMIT :limit OFFSET :offset
                """)
                .param("search", search.strip()).param("limit", limit).param("offset", offset)
                .query(PATIENT).list();
    }
}
