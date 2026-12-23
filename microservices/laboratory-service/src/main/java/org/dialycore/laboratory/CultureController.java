package org.dialycore.laboratory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(CultureController.PATH)
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class CultureController {
    static final String PATH = "/api/lab-cultures";
    private final CultureRecords records;
    private final LaboratoryPatientClient patients;
    private final LaboratoryTreatmentClient treatment;

    CultureController(CultureRecords records, LaboratoryPatientClient patients, LaboratoryTreatmentClient treatment) {
        this.records = records;
        this.patients = patients;
        this.treatment = treatment;
    }

    @PostMapping
    ResponseEntity<Culture> create(@Valid @RequestBody Culture.Create input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(input.patientId(), staff);
        UUID requestId = correlation(request);
        if (input.sessionId() != null) treatment.verify(input.sessionId(), input.patientId(), requestId, staff);
        var culture = records.create(input, actor(staff), key, requestId);
        return ResponseEntity.created(URI.create(PATH + "/" + culture.cultureId())).body(culture);
    }

    @GetMapping
    List<Culture> byPatient(@RequestParam UUID patientId, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.cultures(patientId, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}")
    Culture culture(@PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readCulture(id, actor(staff), correlation(request));
    }

    @PostMapping("/{id}/reports")
    ResponseEntity<CultureReport.Detail> record(@PathVariable UUID id, @Valid @RequestBody CultureReport.Value input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.culture(id).patientId(), staff);
        return created(records.record(id, null, input, null, actor(staff), key, correlation(request)));
    }

    @PostMapping("/{id}/reports/{version}/corrections")
    ResponseEntity<CultureReport.Detail> correct(@PathVariable UUID id, @PathVariable UUID version, @Valid @RequestBody CultureReport.Correction input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.culture(id).patientId(), staff);
        return created(records.record(id, version, input.report(), input.correctionReason(), actor(staff), key, correlation(request)));
    }

    @GetMapping("/{id}/reports")
    List<CultureReport> reports(@PathVariable UUID id, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.reports(id, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}/reports/{version}")
    CultureReport.Detail report(@PathVariable UUID id, @PathVariable UUID version,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readReport(id, version, actor(staff), correlation(request));
    }

    private static ResponseEntity<CultureReport.Detail> created(CultureReport.Detail result) {
        return ResponseEntity.created(URI.create(PATH + "/" + result.report().cultureId() + "/reports/" + result.report().versionId()))
                .body(result);
    }

    private static UUID actor(Jwt staff) {
        return UUID.fromString(staff.getSubject());
    }

    private static UUID correlation(UUID id) {
        return id == null ? UUID.randomUUID() : id;
    }
}
