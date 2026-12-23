package org.dialycore.treatment;

import java.time.ZoneOffset;
import org.dialycore.security.ReportingMonth;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class TreatmentMonthlySummary {
    private final JdbcClient db;

    TreatmentMonthlySummary(JdbcClient db) {
        this.db = db;
    }

    @GetMapping("/internal/reporting/treatment/monthly/{month}")
    Counts summary(@PathVariable String month) {
        var period = ReportingMonth.parse(month);
        return db.sql("""
                WITH sessions AS (
                    SELECT session_id, clinical_state, signed_at FROM dialysis_sessions
                    WHERE clinical_state IN ('IN_PROGRESS','COMPLETED','TERMINATED_EARLY')
                        AND started_at >= :start AND started_at < :end
                )
                SELECT count(*) AS started,
                    count(*) FILTER (WHERE clinical_state = 'IN_PROGRESS') AS in_progress,
                    count(*) FILTER (WHERE clinical_state = 'COMPLETED') AS completed,
                    count(*) FILTER (WHERE clinical_state = 'TERMINATED_EARLY') AS terminated,
                    count(*) FILTER (WHERE signed_at IS NULL AND clinical_state <> 'IN_PROGRESS') AS unsigned_finished,
                    (SELECT count(*) FROM session_complication c JOIN sessions s USING (session_id)) AS complications,
                    (SELECT count(DISTINCT c.session_id) FROM session_complication c JOIN sessions s USING (session_id)) AS affected_sessions
                FROM sessions
                """).param("start", period.atDay(1).atStartOfDay().atOffset(ZoneOffset.UTC))
                .param("end", period.plusMonths(1).atDay(1).atStartOfDay().atOffset(ZoneOffset.UTC))
                .query((row, index) -> new Counts(month, row.getLong("started"), row.getLong("in_progress"),
                        row.getLong("completed"), row.getLong("terminated"), row.getLong("unsigned_finished"),
                        row.getLong("complications"), row.getLong("affected_sessions"))).single();
    }

    record Counts(String month, long started, long inProgress, long completed, long terminated, long unsignedFinished,
                  long complications, long affectedSessions) {}
}
