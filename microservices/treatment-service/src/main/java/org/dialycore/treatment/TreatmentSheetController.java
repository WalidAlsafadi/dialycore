package org.dialycore.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/treatment-sheets")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class TreatmentSheetController {
    private final TreatmentSheets sheets;
    private final PatientClient patients;
    private final OrdersPrescriptionClient prescriptions;
    private final boolean ordersRequired;

    TreatmentSheetController(TreatmentSheets sheets, PatientClient patients, OrdersPrescriptionClient prescriptions,
                             @Value("${dialycore.orders.required:false}") boolean ordersRequired) {
        this.sheets = sheets;
        this.patients = patients;
        this.prescriptions = prescriptions;
        this.ordersRequired = ordersRequired;
    }

    @PostMapping
    ResponseEntity<TreatmentSheet> create(@RequestBody @Valid TreatmentSheet.Create body,
                                         @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
                                         @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                                         @RequestHeader(value = "Idempotency-Key", required = false) UUID key,
                                         JwtAuthenticationToken actor) {
        if (ordersRequired && key == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is required");
        }
        requireOccurrenceVerification(body.scheduleOccurrenceId());
        verifyPatient(body.patientId(), bearer);
        TreatmentSheet sheet = sheets.create(body, actor, correlation(requestId), key);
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
                          @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
                          @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                          JwtAuthenticationToken actor) {
        var current = sheets.get(id);
        if (current.revision() != body.revision() || current.signedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The treatment sheet changed or is locked");
        }
        requireOccurrenceVerification(body.scheduleOccurrenceId());
        boolean starting = current.state() == TreatmentSheet.State.DRAFT
                && body.state() == TreatmentSheet.State.IN_PROGRESS;
        if (starting) requireOccurrenceVerification(current.scheduleOccurrenceId());
        boolean verifyPrescription = ordersRequired && starting;
        if (!verifyPrescription && body.prescriptionVersionId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A prescription version is linked only when starting");
        }
        TreatmentSheet.PrescribedSettings verified = null;
        if (verifyPrescription) {
            if (body.prescriptionVersionId() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "An issued prescription version is required");
            }
            verifyPatient(current.patientId(), bearer);
            verified = prescriptions.verify(body.prescriptionVersionId(), current.patientId(), bearer);
        }
        return sheets.update(id, body, actor, correlation(requestId), verified);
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

    private static void requireOccurrenceVerification(UUID occurrenceId) {
        if (occurrenceId != null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Authenticated Scheduling occurrence verification is unavailable");
        }
    }

    private void verifyPatient(UUID patientId, String bearer) {
        var patient = patients.verify(patientId, bearer);
        if (ordersRequired && !"ACTIVE".equals(patient.status())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient ACTIVE status could not be confirmed");
        }
    }
}
