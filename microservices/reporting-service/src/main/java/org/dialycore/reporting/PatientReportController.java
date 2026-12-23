package org.dialycore.reporting;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports/patients/{id}")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class PatientReportController {
    private final PatientReports patients;

    PatientReportController(PatientReports patients) {
        this.patients = patients;
    }

    @GetMapping
    ResponseEntity<PatientReports.Report> view(@PathVariable UUID id,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int offset, @AuthenticationPrincipal Jwt actor) {
        return response(patients.generate(id, limit, offset, actor, ReportingAuditEvent.Action.GENERATE));
    }

    @PostMapping("/print")
    ResponseEntity<PatientReports.Report> print(@PathVariable UUID id,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int offset, @AuthenticationPrincipal Jwt actor) {
        return response(patients.generate(id, limit, offset, actor, ReportingAuditEvent.Action.PRINT));
    }

    @GetMapping("/history/{section}/{parent}")
    ResponseEntity<PatientReports.History> history(@PathVariable UUID id, @PathVariable String section, @PathVariable UUID parent,
            @RequestParam(required = false) UUID version, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int offset, @AuthenticationPrincipal Jwt actor) {
        return response(patients.history(id, section, parent, version, limit, offset, actor));
    }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
