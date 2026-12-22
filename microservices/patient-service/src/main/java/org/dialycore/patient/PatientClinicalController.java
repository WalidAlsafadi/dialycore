package org.dialycore.patient;

import static org.dialycore.patient.PatientAudit.actorId;
import static org.dialycore.patient.PatientClinicalRecords.*;
import static org.dialycore.patient.PatientLifecycle.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/patients/{patient}")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class PatientClinicalController {
    private final PatientLifecycle lifecycle;
    private final PatientClinicalRecords records;

    PatientClinicalController(PatientLifecycle lifecycle, PatientClinicalRecords records) {
        this.lifecycle = lifecycle;
        this.records = records;
    }

    @GetMapping("/status")
    StatusView status(@PathVariable UUID patient, @AuthenticationPrincipal Jwt principal) {
        return lifecycle.read(patient, actorId(principal));
    }

    @PatchMapping("/status")
    History change(@PathVariable UUID patient, @Valid @RequestBody Change command, @AuthenticationPrincipal Jwt principal) {
        return lifecycle.change(patient, command, actorId(principal));
    }

    @GetMapping("/status-history")
    List<History> statusHistory(@PathVariable UUID patient,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, @AuthenticationPrincipal Jwt principal) {
        return lifecycle.history(patient, actorId(principal), limit, offset);
    }

    @GetMapping("/medical-conditions")
    List<Condition> conditions(@PathVariable UUID patient,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, @AuthenticationPrincipal Jwt principal) {
        return records.conditions(patient, actorId(principal), limit, offset);
    }

    @PostMapping("/medical-conditions")
    ResponseEntity<Condition> addCondition(@PathVariable UUID patient, @Valid @RequestBody ConditionInput input,
                                          @RequestHeader("Idempotency-Key") UUID key,
                                          @AuthenticationPrincipal Jwt principal) {
        return created(records.addCondition(patient, input, actorId(principal), key));
    }

    @PatchMapping("/medical-conditions/{id}")
    Condition updateCondition(@PathVariable UUID patient, @PathVariable UUID id, @Valid @RequestBody ConditionUpdate input,
                              @AuthenticationPrincipal Jwt principal) {
        return records.updateCondition(patient, id, input, actorId(principal));
    }

    @GetMapping("/allergies")
    List<Allergy> allergies(@PathVariable UUID patient,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, @AuthenticationPrincipal Jwt principal) {
        return records.allergies(patient, actorId(principal), limit, offset);
    }

    @PostMapping("/allergies")
    ResponseEntity<Allergy> addAllergy(@PathVariable UUID patient, @Valid @RequestBody AllergyInput input,
                                      @RequestHeader("Idempotency-Key") UUID key,
                                      @AuthenticationPrincipal Jwt principal) {
        return created(records.addAllergy(patient, input, actorId(principal), key));
    }

    @GetMapping("/allergy-status")
    AllergyView allergyStatus(@PathVariable UUID patient, @AuthenticationPrincipal Jwt principal) {
        return records.allergyStatus(patient, actorId(principal));
    }

    @PatchMapping("/allergy-status")
    AllergyView declareAllergyStatus(@PathVariable UUID patient, @Valid @RequestBody AllergyStatusInput input,
                                     @AuthenticationPrincipal Jwt principal) {
        return records.declareAllergyStatus(patient, input.status(), actorId(principal));
    }

    @GetMapping("/surgery-history")
    List<Surgery> surgeryHistory(@PathVariable UUID patient,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, @AuthenticationPrincipal Jwt principal) {
        return records.surgeries(patient, actorId(principal), limit, offset);
    }

    @PostMapping("/surgery-history")
    ResponseEntity<Surgery> addSurgery(@PathVariable UUID patient, @Valid @RequestBody SurgeryInput input,
                                      @RequestHeader("Idempotency-Key") UUID key,
                                      @AuthenticationPrincipal Jwt principal) {
        return created(records.addSurgery(patient, input, actorId(principal), key));
    }

    @GetMapping("/emergency-contact")
    Contact contact(@PathVariable UUID patient, @AuthenticationPrincipal Jwt principal) {
        return records.contact(patient, actorId(principal));
    }

    @PostMapping("/emergency-contact")
    ResponseEntity<Contact> addContact(@PathVariable UUID patient, @Valid @RequestBody ContactInput input,
                                      @RequestHeader("Idempotency-Key") UUID key,
                                      @AuthenticationPrincipal Jwt principal) {
        return created(records.addContact(patient, input, actorId(principal), key));
    }

    @PutMapping("/emergency-contact")
    Contact updateContact(@PathVariable UUID patient, @Valid @RequestBody ContactInput input,
                          @AuthenticationPrincipal Jwt principal) {
        return records.updateContact(patient, input, actorId(principal));
    }

    private static <T> ResponseEntity<T> created(T body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }
}
