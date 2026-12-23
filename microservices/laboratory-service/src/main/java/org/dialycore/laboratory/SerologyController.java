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
@RequestMapping(SerologyController.PATH)
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class SerologyController {
    static final String PATH = "/api/viral-serologies";
    private final SerologyRecords records;
    private final LaboratoryPatientClient patients;

    SerologyController(SerologyRecords records, LaboratoryPatientClient patients) {
        this.records = records;
        this.patients = patients;
    }

    @PostMapping
    ResponseEntity<ViralSerology> create(@Valid @RequestBody ViralSerology.Create input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(input.patientId(), staff);
        var serology = records.create(input, actor(staff), key, correlation(request));
        return ResponseEntity.created(URI.create(PATH + "/" + serology.serologyId())).body(serology);
    }

    @GetMapping
    List<ViralSerology> byPatient(@RequestParam UUID patientId, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.serologies(patientId, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}")
    ViralSerology serology(@PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readSerology(id, actor(staff), correlation(request));
    }

    @PostMapping("/{id}/results")
    ResponseEntity<SerologyResult> record(@PathVariable UUID id, @Valid @RequestBody SerologyResult.Value input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.serology(id).patientId(), staff);
        return created(records.record(id, null, input, null, actor(staff), key, correlation(request)));
    }

    @PostMapping("/{id}/results/{version}/corrections")
    ResponseEntity<SerologyResult> correct(@PathVariable UUID id, @PathVariable UUID version, @Valid @RequestBody SerologyResult.Correction input,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(value = "X-Request-Id", required = false) UUID request,
            @AuthenticationPrincipal Jwt staff) {
        patients.requireActive(records.serology(id).patientId(), staff);
        return created(records.record(id, version, input.result(), input.correctionReason(), actor(staff), key, correlation(request)));
    }

    @GetMapping("/{id}/results")
    List<SerologyResult> results(@PathVariable UUID id, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.results(id, limit, offset, actor(staff), correlation(request));
    }

    @GetMapping("/{id}/results/{version}")
    SerologyResult result(@PathVariable UUID id, @PathVariable UUID version,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, @AuthenticationPrincipal Jwt staff) {
        return records.readResult(id, version, actor(staff), correlation(request));
    }

    private static ResponseEntity<SerologyResult> created(SerologyResult result) {
        return ResponseEntity.created(URI.create(PATH + "/" + result.serologyId() + "/results/" + result.versionId()))
                .body(result);
    }

    private static UUID actor(Jwt staff) {
        return UUID.fromString(staff.getSubject());
    }

    private static UUID correlation(UUID id) {
        return id == null ? UUID.randomUUID() : id;
    }
}
