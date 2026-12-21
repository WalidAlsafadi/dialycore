package org.dialycore.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/treatment-sheets")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class TreatmentSheetController {
    private final TreatmentSheets sheets;
    private final PatientClient patients;

    TreatmentSheetController(TreatmentSheets sheets, PatientClient patients) {
        this.sheets = sheets;
        this.patients = patients;
    }

    @PostMapping
    ResponseEntity<TreatmentSheet> create(@RequestBody @Valid TreatmentSheet.Create body,
                                         @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
                                         @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                                         JwtAuthenticationToken actor) {
        patients.verify(body.patientId(), bearer);
        TreatmentSheet sheet = sheets.create(body, actor, correlation(requestId));
        return ResponseEntity.created(URI.create("/api/treatment-sheets/" + sheet.sessionId())).body(sheet);
    }

    @GetMapping("/{id}")
    TreatmentSheet get(@PathVariable UUID id) {
        return sheets.get(id);
    }

    @GetMapping
    List<TreatmentSheet> byPatient(@RequestParam UUID patientId,
                                  @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                                  @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return sheets.byPatient(patientId, limit, offset);
    }

    @PutMapping("/{id}")
    TreatmentSheet update(@PathVariable UUID id, @RequestBody @Valid TreatmentSheet.Update body,
                          @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                          JwtAuthenticationToken actor) {
        return sheets.update(id, body, actor, correlation(requestId));
    }

    @PostMapping("/{id}/sign")
    TreatmentSheet sign(@PathVariable UUID id, @RequestBody @Valid TreatmentSheet.Sign body,
                        @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                        JwtAuthenticationToken actor) {
        return sheets.sign(id, body, actor, correlation(requestId));
    }

    private static UUID correlation(UUID requestId) {
        return requestId == null ? UUID.randomUUID() : requestId;
    }
}
