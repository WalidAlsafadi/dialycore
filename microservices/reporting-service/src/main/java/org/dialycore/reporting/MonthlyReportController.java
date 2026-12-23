package org.dialycore.reporting;

import org.dialycore.security.ReportingAuditEvent;
import org.dialycore.security.ReportingMonth;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports/unit/monthly/{month}")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class MonthlyReportController {
    private final MonthlyReports reports;

    MonthlyReportController(MonthlyReports reports) {
        this.reports = reports;
    }

    @GetMapping
    ResponseEntity<MonthlyReports.Report> report(@PathVariable String month, @AuthenticationPrincipal Jwt actor) {
        return response(month, actor, ReportingAuditEvent.Action.GENERATE);
    }

    @PostMapping("/print")
    ResponseEntity<MonthlyReports.Report> print(@PathVariable String month, @AuthenticationPrincipal Jwt actor) {
        return response(month, actor, ReportingAuditEvent.Action.PRINT);
    }

    private ResponseEntity<MonthlyReports.Report> response(String month, Jwt actor, ReportingAuditEvent.Action action) {
        var body = reports.generate(ReportingMonth.parse(month), actor, action);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
