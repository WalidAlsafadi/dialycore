package org.dialycore.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class PatientReportsTest {
    private final ReportSources owners = mock(ReportSources.class);
    private final ReportAudit audit = mock(ReportAudit.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final PatientReports reports = new PatientReports(owners, audit, json);
    private final UUID patient = UUID.randomUUID();
    private final Jwt actor = Jwt.withTokenValue("fixture").header("alg", "test").subject(UUID.randomUUID().toString()).build();

    @Test
    void rejectsMissingPatientAuthorityBeforeReadingClinicalSources() {
        when(owners.read("patient-service", "/api/patients/" + patient, Map.of(), actor))
                .thenThrow(new ReportSources.Failure(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> reports.generate(patient, 10, 0, actor, ReportingAuditEvent.Action.GENERATE))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(audit);
        verify(owners).read("patient-service", "/api/patients/" + patient, Map.of(), actor);
        verifyNoMoreInteractions(owners);
    }

    @Test
    void distinguishesEmptyAndUnavailableSourcesAndRedactsFields() {
        when(owners.read(anyString(), anyString(), anyMap(), eq(actor)))
                .thenThrow(new ReportSources.Failure(HttpStatus.SERVICE_UNAVAILABLE));
        doReturn(json.createObjectNode().put("patientId", patient.toString()))
                .when(owners).read("patient-service", "/api/patients/" + patient, Map.of(), actor);
        var page = Map.of("patientId", patient, "limit", 10, "offset", 0);
        doReturn(json.createArrayNode()).when(owners).read("scheduling-service", "/api/schedule-occurrences", page, actor);
        var sheet = json.readTree("""
                {"patientId":"%s","state":"COMPLETED","signerName":"not in projection",
                 "measurements":{"weightBeforeKg":75,"notes":"not in projection"}}
                """.formatted(patient));
        doReturn(json.createArrayNode().add(sheet)).when(owners).read("treatment-service", "/api/treatment-sheets", page, actor);
        var report = reports.generate(patient, 10, 0, actor, ReportingAuditEvent.Action.GENERATE);
        assertThat(report.sections().get("appointments").records()).isEmpty();
        assertThat(report.sections().get("cultures").status()).isEqualTo("UNAVAILABLE");
        assertThat(report.sections().get("cultures").records()).isNull();
        assertThat(report.sections().get("treatments").records().getFirst().toString())
                .contains("weightBeforeKg").doesNotContain("signerName", "notes");
        verify(audit).acknowledge(new ReportingAuditEvent(report.reportId(), ReportingAuditEvent.Kind.PATIENT,
                ReportingAuditEvent.Action.GENERATE, patient), actor);
    }
}
