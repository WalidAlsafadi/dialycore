package org.dialycore.patient;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
class PatientController {
    private final PatientRepository patients;
    private final int defaultPageSize;

    PatientController(PatientRepository patients, @Value("${dialycore.patient.default-page-size}") int defaultPageSize) {
        this.patients = patients;
        this.defaultPageSize = defaultPageSize;
    }

    @PostMapping("/api/patients")
    ResponseEntity<Patient> create(@Valid @RequestBody Patient.Create input, @AuthenticationPrincipal Jwt principal) {
        try {
            Patient patient = patients.insert(input, principal == null ? null : PatientAudit.actorId(principal));
            return ResponseEntity.created(URI.create("/api/patients/" + patient.patientId())).body(patient);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A patient already has one of these identifiers");
        }
    }

    @GetMapping("/api/patients/{id}")
    Patient get(@PathVariable UUID id) {
        return patients.find(id).orElseThrow(PatientController::notFound);
    }

    @GetMapping("/api/patients")
    List<Patient> search(
            @RequestParam(defaultValue = "") @Size(max = 160) String search,
            @RequestParam(required = false) @Min(1) @Max(100) Integer limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset
    ) {
        return patients.search(search, limit == null ? defaultPageSize : limit, offset);
    }

    @GetMapping("/internal/patients/{id}")
    Patient.Reference reference(@PathVariable UUID id) {
        return patients.findReference(id).orElseThrow(PatientController::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found");
    }
}
