package org.dialycore.reporting;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.util.Map;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
class MonthlyReports {
    private final ReportSources owners;
    private final ReportAudit audit;

    MonthlyReports(ReportSources owners, ReportAudit audit) {
        this.owners = owners;
        this.audit = audit;
    }

    Report generate(YearMonth month, Jwt actor, ReportingAuditEvent.Action action) {
        var appointments = scheduling(month, actor);
        var treatments = treatment(month, actor);
        UUID reportId = UUID.randomUUID();
        audit.acknowledge(new ReportingAuditEvent(reportId, ReportingAuditEvent.Kind.UNIT, action, null), actor);
        return new Report(reportId, month.toString(), month.atDay(1), month.plusMonths(1).atDay(1), Instant.now(),
                appointments, treatments, Map.of(
                        "machineCapacityUtilization", new Metric(null, null,
                                "Unavailable. Historical staffed capacity and actual machine use are not recorded."),
                        "infections", new Metric(null, null,
                                "Unavailable. No approved infection classification is recorded.")));
    }

    private Source scheduling(YearMonth month, Jwt actor) {
        try {
            var data = read("scheduling", month, actor);
            String zone = ZoneId.of(data.path("zone").asString("")).getId();
            long total = count(data, "total"), scheduled = count(data, "scheduled"), attended = count(data, "attended"),
                    missed = count(data, "missed"), cancelled = count(data, "cancelled"), rescheduled = count(data, "rescheduled");
            verifyPartition(total, scheduled, attended, missed, cancelled, rescheduled);
            long settled = attended + missed;
            return new Source("AVAILABLE", zone, Map.of(
                    "bookedAppointments", new Metric(scheduled + settled, total,
                            "Scheduled, attended or missed occurrence rows out of all occurrence rows by appointment date."),
                    "scheduled", new Metric(scheduled, scheduled + settled, "Occurrences still scheduled out of booked occurrences."),
                    "attended", new Metric(attended, settled, "Attended occurrences out of attended or missed occurrences."),
                    "missed", new Metric(missed, settled, "Missed occurrences out of attended or missed occurrences."),
                    "cancelled", new Metric(cancelled, total, "Cancelled occurrences out of all recorded occurrences."),
                    "rescheduled", new Metric(rescheduled, total, "Superseded occurrence rows out of all recorded occurrences.")));
        } catch (ReportSources.Failure rejected) {
            return unavailable(rejected);
        } catch (DateTimeException invalidZone) {
            return new Source("UNAVAILABLE", null, null);
        }
    }

    private Source treatment(YearMonth month, Jwt actor) {
        try {
            var data = read("treatment", month, actor);
            long started = count(data, "started"), inProgress = count(data, "inProgress"), completed = count(data, "completed"),
                    terminated = count(data, "terminated"), unsigned = count(data, "unsignedFinished"),
                    complications = count(data, "complications"), affected = count(data, "affectedSessions");
            verifyPartition(started, inProgress, completed, terminated);
            long finished = completed + terminated;
            if (unsigned > finished || affected > started || affected > complications) throw invalid();
            return new Source("AVAILABLE", "UTC", Map.of(
                    "started", new Metric(started, started, "Staff treatment sheets with a start timestamp in the UTC month."),
                    "inProgress", new Metric(inProgress, started, "Currently in-progress sheets out of started staff sheets."),
                    "completed", new Metric(completed, started, "Completed sheets out of started staff sheets."),
                    "terminatedEarly", new Metric(terminated, started, "Early terminations out of started staff sheets."),
                    "unsignedFinished", new Metric(unsigned, finished, "Unsigned sheets out of completed or terminated sheets."),
                    "complicationEvents", new Metric(complications, started, "Recorded complication events on the started sheets."),
                    "sessionsWithComplications", new Metric(affected, started, "Distinct started sheets with recorded complications.")));
        } catch (ReportSources.Failure rejected) {
            return unavailable(rejected);
        }
    }

    private JsonNode read(String service, YearMonth month, Jwt actor) {
        var data = owners.read(service + "-service", "/internal/reporting/" + service + "/monthly/" + month,
                Map.of(), actor);
        if (!month.toString().equals(data.path("month").asString(""))) throw invalid();
        return data;
    }

    private static long count(JsonNode data, String field) {
        var value = data.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw invalid();
        return value.longValue();
    }

    private static void verifyPartition(long total, long... counts) {
        long remainder = total;
        for (long count : counts) {
            if (count > remainder) throw invalid();
            remainder -= count;
        }
        if (remainder != 0) throw invalid();
    }

    private static ReportSources.Failure invalid() {
        return new ReportSources.Failure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private static Source unavailable(ReportSources.Failure rejected) {
        return new Source(rejected.status() == HttpStatus.FORBIDDEN ? "FORBIDDEN" : "UNAVAILABLE", null, null);
    }

    record Metric(Long count, Long denominator, String definition) {}
    record Source(String status, String zone, Map<String, Metric> metrics) {}
    record Report(UUID reportId, String month, LocalDate startInclusive, LocalDate endExclusive, Instant generatedAt,
                  Source appointments, Source treatments, Map<String, Metric> unavailableMetrics) {}
}
