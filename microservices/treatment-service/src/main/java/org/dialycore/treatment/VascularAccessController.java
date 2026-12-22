package org.dialycore.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import java.util.UUID;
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

@RestController
@RequestMapping("/api/vascular-accesses")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class VascularAccessController {
    private final VascularAccesses accesses;
    private final PatientClient patients;

    VascularAccessController(VascularAccesses accesses, PatientClient patients) {
        this.accesses = accesses;
        this.patients = patients;
    }

    @PostMapping
    ResponseEntity<VascularAccess> register(@Valid @RequestBody VascularAccess.Create input,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer, @RequestHeader("Idempotency-Key") UUID key,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        PatientClient.requireActive(patients.verify(input.patientId(), bearer));
        var access = accesses.register(input, actor, key, correlation(request));
        return ResponseEntity.created(URI.create("/api/vascular-accesses/" + access.accessId())).body(access);
    }

    @GetMapping
    List<VascularAccess> list(@RequestParam UUID patientId, @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                              @RequestParam(defaultValue = "0") @Min(0) int offset, JwtAuthenticationToken actor) {
        return accesses.list(patientId, limit, offset, actor, UUID.randomUUID());
    }

    @GetMapping("/primary")
    VascularAccess primary(@RequestParam UUID patientId, JwtAuthenticationToken actor) {
        return accesses.primary(patientId, actor, UUID.randomUUID());
    }

    @GetMapping("/{id}")
    VascularAccess read(@PathVariable UUID id, JwtAuthenticationToken actor) {
        return accesses.read(id, actor, UUID.randomUUID());
    }

    @PutMapping("/{id}/end")
    VascularAccess end(@PathVariable UUID id, @Valid @RequestBody VascularAccess.End command,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        return accesses.end(id, command.endedDate(), actor, correlation(request));
    }

    @PutMapping("/{id}/primary")
    VascularAccess selectPrimary(@PathVariable UUID id, @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        UUID patient = accesses.get(id).patientId();
        PatientClient.requireActive(patients.verify(patient, bearer));
        return accesses.selectPrimary(id, patient, actor, correlation(request));
    }

    private static UUID correlation(UUID request) {
        return request == null ? UUID.randomUUID() : request;
    }
}
