package org.dialycore.audit;

import jakarta.validation.Valid;
import java.sql.Types;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty("dialycore.reporting.client-certificate")
class ReportingAuditController {
    private final JdbcClient db;

    ReportingAuditController(JdbcClient db) {
        this.db = db;
    }

    @PostMapping(ReportingAuditEvent.PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void audit(@Valid @RequestBody ReportingAuditEvent event, JwtAuthenticationToken actor) {
        var grants = actor.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        boolean patient = event.kind() == ReportingAuditEvent.Kind.PATIENT;
        if (!grants.contains(patient ? "reporting.patient.read" : "reporting.unit.read")
                || (patient && !grants.contains("patient.read"))
                || (event.action() == ReportingAuditEvent.Action.PRINT && !grants.contains("reporting.export"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Reporting permission required");
        }
        int saved = db.sql("""
                INSERT INTO audit_event (event_id, source_service, event_category, action, outcome, actor_type,
                    actor_user_id, patient_id, entity_type, entity_id, correlation_id, occurred_at)
                VALUES (:id, 'reporting-service', 'REPORTING', :action, 'SUCCESS', 'STAFF', :actor,
                    :patient, :kind, :id, :id, CURRENT_TIMESTAMP) ON CONFLICT (event_id) DO NOTHING
                """).param("id", event.reportId()).param("actor", UUID.fromString(actor.getToken().getSubject()))
                .param("patient", event.patientId(), Types.OTHER).param("kind", event.kind().name() + "_REPORT")
                .param("action", event.action() == ReportingAuditEvent.Action.PRINT ? "REPORT_PRINT_REQUESTED" : "REPORT_GENERATED")
                .update();
        if (saved != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Report audit ID already in use");
    }
}
