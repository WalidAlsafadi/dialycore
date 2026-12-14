package org.dialycore.treatment;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class TreatmentRepository {
    private static final String COLUMNS = """
            session_id, patient_id, kind, planned_start_at, started_at, ended_at, created_at
            """;

    private static final RowMapper<DialysisSession> SESSION = (row, index) -> new DialysisSession(
            row.getObject("session_id", UUID.class),
            row.getObject("patient_id", UUID.class),
            DialysisSession.Kind.valueOf(row.getString("kind")),
            row.getObject("planned_start_at", OffsetDateTime.class),
            row.getObject("started_at", OffsetDateTime.class),
            row.getObject("ended_at", OffsetDateTime.class),
            row.getObject("created_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    TreatmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    DialysisSession insert(DialysisSession.Create input) {
        return jdbc.sql("""
                INSERT INTO dialysis_sessions (
                    session_id, patient_id, kind, planned_start_at, started_at, ended_at
                ) VALUES (:id, :patientId, :kind, :planned, :started, :ended)
                RETURNING
                """ + COLUMNS)
                .param("id", UUID.randomUUID()).param("patientId", input.patientId())
                .param("kind", input.kind().name())
                .param("planned", input.plannedStartAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("started", input.startedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("ended", input.endedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .query(SESSION).single();
    }

    Optional<DialysisSession> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM dialysis_sessions WHERE session_id = :id")
                .param("id", id).query(SESSION).optional();
    }

    List<DialysisSession> byPatient(UUID patientId, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM dialysis_sessions WHERE patient_id = :patientId
                 ORDER BY created_at DESC, session_id
                 LIMIT :limit OFFSET :offset
                """)
                .param("patientId", patientId).param("limit", limit).param("offset", offset)
                .query(SESSION).list();
    }
}
