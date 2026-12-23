package org.dialycore.scheduling;

import org.dialycore.security.ReportingMonth;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class SchedulingMonthlySummary {
    private final JdbcClient db;
    private final String zone;

    SchedulingMonthlySummary(JdbcClient db, @Value("${dialycore.scheduling.zone:UTC}") String zone) {
        this.db = db;
        this.zone = zone;
    }

    @GetMapping("/internal/reporting/scheduling/monthly/{month}")
    Counts summary(@PathVariable String month) {
        var period = ReportingMonth.parse(month);
        return db.sql("""
                SELECT count(*) AS total,
                    count(*) FILTER (WHERE status = 'SCHEDULED') AS scheduled,
                    count(*) FILTER (WHERE status = 'ATTENDED') AS attended,
                    count(*) FILTER (WHERE status = 'MISSED') AS missed,
                    count(*) FILTER (WHERE status = 'CANCELLED') AS cancelled,
                    count(*) FILTER (WHERE status = 'RESCHEDULED') AS rescheduled
                FROM schedule_occurrence WHERE appointment_date >= :start AND appointment_date < :end
                """).param("start", period.atDay(1)).param("end", period.plusMonths(1).atDay(1))
                .query((row, index) -> new Counts(month, zone, row.getLong("total"), row.getLong("scheduled"),
                        row.getLong("attended"), row.getLong("missed"), row.getLong("cancelled"), row.getLong("rescheduled")))
                .single();
    }

    record Counts(String month, String zone, long total, long scheduled, long attended, long missed, long cancelled, long rescheduled) {}
}
