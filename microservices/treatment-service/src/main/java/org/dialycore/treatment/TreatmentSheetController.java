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
    private final SchedulingOccurrenceClient occurrences;
    private final boolean ordersRequired;

    TreatmentSheetController(TreatmentSheets sheets, PatientClient patients, OrdersPrescriptionClient prescriptions,
                             SchedulingOccurrenceClient occurrences,
                             @Value("${dialycore.orders.required:false}") boolean ordersRequired) {
        this.sheets = sheets;
        this.patients = patients;
        this.prescriptions = prescriptions;
        this.occurrences = occurrences;
        this.ordersRequired = ordersRequired;
    }

    @PostMapping
    ResponseEntity<TreatmentSheet> create(@RequestBody @Valid TreatmentSheet.Create body,
                                         @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
                                         @RequestHeader(value = "X-Request-Id", required = false) UUID requestId,
                                         @RequestHeader(value = "Idempotency-Key", required = false) UUID key,
                                         JwtAuthenticationToken actor) {
        UUID occurrenceId = body.scheduleOccurrenceId();
        if ((ordersRequired || occurrenceId != null || body.vascularAccessId() != null) && key == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is required");
        }
        if (body.vascularAccessId() != null) requireVascularUse(actor);
        verifyPatient(body.patientId(), bearer);
        var existing = sheets.replay(body, actor, key);
        TreatmentSheet sheet;
        if (existing.isPresent()) {
            sheet = existing.get();
        } else {
            if (occurrenceId != null) occurrences.verify(occurrenceId, body.patientId());
            sheet = sheets.create(body, actor, correlation(requestId), key);
        }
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
        boolean starting = current.state() == TreatmentSheet.State.DRAFT
                && body.state() == TreatmentSheet.State.IN_PROGRESS;
        boolean selectingAccess = body.vascularAccessId() != null && !body.vascularAccessId().equals(current.vascularAccessId());
        if (selectingAccess && (current.state() != TreatmentSheet.State.DRAFT || !current.state().canMoveTo(body.state()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Vascular access can only be selected on a draft");
        }
        if (selectingAccess || (starting && current.vascularAccessId() != null)) requireVascularUse(actor);
        UUID requested = body.scheduleOccurrenceId();
        UUID linked = current.scheduleOccurrenceId();
        boolean attaching = linked == null && requested != null;
        if (requested != null && !requested.equals(linked)
                && (linked != null || current.state() != TreatmentSheet.State.DRAFT || !current.state().canMoveTo(body.state()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The scheduling occurrence can only be linked once on a draft");
        }
        UUID occurrence = attaching ? requested : linked;
        boolean verifyPrescription = starting && (ordersRequired || occurrence != null);
        if (!verifyPrescription && body.prescriptionVersionId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A prescription version is linked only when starting");
        }
        TreatmentSheet.PrescribedSettings verified = null;
        if (starting || attaching || selectingAccess) verifyPatient(current.patientId(), bearer);
        if (verifyPrescription) {
            if (body.prescriptionVersionId() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "An issued prescription version is required");
            }
            verified = prescriptions.verify(body.prescriptionVersionId(), current.patientId(), bearer);
        }
        if (attaching || (starting && occurrence != null)) occurrences.verify(occurrence, current.patientId());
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

    private static void requireVascularUse(JwtAuthenticationToken actor) {
        if (actor.getAuthorities().stream().noneMatch(grant -> grant.getAuthority().equals("treatment.access.use"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Vascular access use permission is required");
        }
    }

    private void verifyPatient(UUID patientId, String bearer) {
        PatientClient.requireActive(patients.verify(patientId, bearer));
    }
}
