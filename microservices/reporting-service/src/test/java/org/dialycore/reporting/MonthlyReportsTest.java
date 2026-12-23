package org.dialycore.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class MonthlyReportsTest {
    private final ReportSources owners = mock(ReportSources.class);
    private final ReportAudit audit = mock(ReportAudit.class);
    private final MonthlyReports reports = new MonthlyReports(owners, audit);
    private final JsonMapper json = JsonMapper.builder().build();
    private final YearMonth month = YearMonth.of(2025, 6);
    private final Jwt actor = Jwt.withTokenValue("fixture").header("alg", "test").subject(UUID.randomUUID().toString()).build();

    @Test
    void countsBookedAppointmentsWithoutCancelledOrRescheduledRows() {
        scheduling("""
                {"month":"2025-06","zone":"UTC","total":7,"scheduled":1,"attended":2,"missed":1,"cancelled":1,"rescheduled":2}
                """);
        when(owners.read("treatment-service", "/internal/reporting/treatment/monthly/2025-06", Map.of(), actor))
                .thenReturn(json.readTree("""
                        {"month":"2025-06","started":5,"inProgress":1,"completed":3,"terminated":1,
                         "unsignedFinished":2,"complications":3,"affectedSessions":1}
                        """));
        var report = reports.generate(month, actor, ReportingAuditEvent.Action.GENERATE);
        assertThat(report.appointments().metrics().get("bookedAppointments").count()).isEqualTo(4L);
        assertThat(report.appointments().metrics().get("attended").denominator()).isEqualTo(3L);
        assertThat(report.treatments().metrics().get("unsignedFinished").denominator()).isEqualTo(4L);
        assertThat(report.treatments().metrics().get("sessionsWithComplications").count()).isEqualTo(1L);
        assertThat(report.unavailableMetrics().get("infections").count()).isNull();
        verify(audit).acknowledge(new ReportingAuditEvent(report.reportId(), ReportingAuditEvent.Kind.UNIT,
                ReportingAuditEvent.Action.GENERATE, null), actor);
    }

    @Test
    void refusesIncompleteCountsAndNeverSubstitutesZero() {
        scheduling("""
                {"month":"2025-06","zone":"UTC","total":0,"scheduled":0,"attended":0,"missed":0,"cancelled":0}
                """);
        when(owners.read("treatment-service", "/internal/reporting/treatment/monthly/2025-06", Map.of(), actor))
                .thenThrow(new ReportSources.Failure(HttpStatus.FORBIDDEN));
        var report = reports.generate(month, actor, ReportingAuditEvent.Action.GENERATE);
        assertThat(report.appointments().status()).isEqualTo("UNAVAILABLE");
        assertThat(report.appointments().metrics()).isNull();
        assertThat(report.treatments().status()).isEqualTo("FORBIDDEN");
        assertThat(report.treatments().metrics()).isNull();
    }

    private void scheduling(String response) {
        when(owners.read("scheduling-service", "/internal/reporting/scheduling/monthly/2025-06", Map.of(), actor))
                .thenReturn(json.readTree(response));
    }
}
