package org.dialycore.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
class TreatmentController {
    private final TreatmentRepository sessions;
    private final PatientClient patients;

    TreatmentController(TreatmentRepository sessions, PatientClient patients) {
        this.sessions = sessions;
        this.patients = patients;
    }

    @PostMapping("/api/dialysis-sessions")
    ResponseEntity<DialysisSession> create(@Valid @RequestBody DialysisSession.Create input,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @AuthenticationPrincipal Jwt principal) {
        if (!input.hasValidTiming()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A planned session needs only a planned start. A performed session needs a start and a later end.");
        }
        PatientClient.Reference patient = authorization == null
                ? patients.verify(input.patientId()) : patients.verify(input.patientId(), authorization);
        if (principal != null) PatientClient.requireActive(patient);
        DialysisSession session = sessions.insert(input);
        return ResponseEntity.created(URI.create("/api/dialysis-sessions/" + session.sessionId()))
                .header("X-Verified-Patient-Number", patient.hospitalPatientNumber())
                .body(session);
    }

    @GetMapping("/api/dialysis-sessions/{id}")
    DialysisSession get(@PathVariable UUID id) {
        return sessions.find(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Dialysis session not found"));
    }

    @GetMapping("/api/dialysis-sessions")
    List<DialysisSession> forPatient(
            @RequestParam UUID patientId,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset
    ) {
        return sessions.byPatient(patientId, limit, offset);
    }
}
