package org.dialycore.treatment;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class LaboratoryReferenceController {
    private final TreatmentSheets sheets;
    private final TreatmentAudit audit;

    LaboratoryReferenceController(TreatmentSheets sheets, TreatmentAudit audit) {
        this.sheets = sheets;
        this.audit = audit;
    }

    @GetMapping("/internal/treatment-sheets/{id}/laboratory-reference")
    Reference reference(@PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID correlation, JwtAuthenticationToken actor) {
        var sheet = sheets.get(id);
        audit.sheet("SHEET_LABORATORY_REFERENCE_READ", sheet, actor, correlation == null ? UUID.randomUUID() : correlation);
        return new Reference(sheet.sessionId(), sheet.patientId());
    }

    record Reference(UUID sessionId, UUID patientId) {}
}
