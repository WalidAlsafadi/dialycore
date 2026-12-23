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
@RequestMapping(LaboratoryController.PATH)
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class LaboratoryController {
    static final String PATH = "/api/lab-investigations";
    private final LaboratoryRecords records;
    private final LaboratoryPatientClient patients;

    LaboratoryController(LaboratoryRecords records, LaboratoryPatientClient patients) {
        this.records = records;
        this.patients = patients;
    }

    @PostMapping
    ResponseEntity<LabInvestigation> create(@Valid @RequestBody LabInvestigation.Create input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(input.patientId(), staff);
        var investigation = records.create(input, actor(staff), key, correlation(request));
        return ResponseEntity.created(URI.create(PATH + "/" + investigation.investigationId())).body(investigation);
    }

    @GetMapping
    List<LabInvestigation> byPatient(@RequestParam UUID patientId, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.investigations(patientId, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}")
    LabInvestigation investigation(@PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readInvestigation(id, actor(staff), correlation(request));
    }

    @PostMapping("/{id}/results")
    ResponseEntity<LabResult> record(@PathVariable UUID id, @Valid @RequestBody LabResult.Value input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.investigation(id).patientId(), staff);
        return created(records.record(id, null, input, null, actor(staff), key, correlation(request)));
    }

    @PostMapping("/{id}/results/{version}/corrections")
    ResponseEntity<LabResult> correct(@PathVariable UUID id, @PathVariable UUID version, @Valid @RequestBody LabResult.Correction input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.investigation(id).patientId(), staff);
        return created(records.record(id, version, input.result(), input.correctionReason(), actor(staff), key, correlation(request)));
    }

    @GetMapping("/{id}/results")
    List<LabResult> results(@PathVariable UUID id, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.results(id, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}/results/{version}")
    LabResult result(@PathVariable UUID id, @PathVariable UUID version,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readResult(id, version, actor(staff), correlation(request));
    }

    private static ResponseEntity<LabResult> created(LabResult result) {
        return ResponseEntity.created(URI.create(PATH + "/" + result.investigationId() + "/results/" + result.versionId()))
                .body(result);
    }

    private static UUID actor(Jwt staff) {
        return UUID.fromString(staff.getSubject());
    }

    private static UUID correlation(UUID id) {
        return id == null ? UUID.randomUUID() : id;
    }
}
