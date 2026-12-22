package org.dialycore.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class PatientAuditTest {
    @Test
    void surfacesStorageFailureWithoutReturningClinicalData() {
        var db = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        when(db.sql(anyString()).param(eq("id"), any(UUID.class)).param(eq("event"), anyString())
                .param(eq("payload"), anyString()).update()).thenThrow(new DataIntegrityViolationException("test outbox failure"));
        var audit = new PatientAudit(db, JsonMapper.builder().build());
        UUID patient = UUID.randomUUID();
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> audit.record("PATIENT_STATUS_CHANGED", "PATIENT_STATUS_HISTORY",
                        UUID.randomUUID(), patient, UUID.randomUUID()))
                .satisfies(failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
