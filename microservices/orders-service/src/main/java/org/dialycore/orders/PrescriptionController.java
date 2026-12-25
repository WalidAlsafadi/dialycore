package org.dialycore.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
class PrescriptionController {
    private final PrescriptionOrders orders;
    private final OrderPatients patients;

    PrescriptionController(PrescriptionOrders orders, OrderPatients patients) {
        this.orders = orders;
        this.patients = patients;
    }

    @PostMapping("/api/prescriptions")
    ResponseEntity<Prescription> draft(@RequestBody @Valid Prescription.Draft body,
                                       @RequestHeader("Idempotency-Key") UUID key,
                                       @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                       JwtAuthenticationToken actor) {
        patients.verify(body.patientId(), authorization);
        var draft = orders.draft(body, key, actor);
        return ResponseEntity.created(URI.create("/api/prescriptions/" + draft.versionId())).body(draft);
    }

    @GetMapping("/api/prescriptions")
    List<Prescription> byPatient(@RequestParam UUID patientId,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, JwtAuthenticationToken actor) {
        return orders.byPatient(patientId, canReadDrafts(actor), limit, offset);
    }

    @GetMapping("/api/prescriptions/{versionId}")
    Prescription read(@PathVariable UUID versionId, JwtAuthenticationToken actor) {
        var version = orders.get(versionId);
        if (version.status() == Prescription.Status.DRAFT && !canReadDrafts(actor)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription version not found");
        }
        return version;
    }

    @PostMapping("/api/prescriptions/{versionId}/issue")
    Prescription issue(@PathVariable UUID versionId, JwtAuthenticationToken actor,
                       @RequestHeader(value = "X-Request-Id", required = false) UUID requestId) {
        return orders.issue(versionId, actor, correlation(requestId));
    }

    @PostMapping("/api/prescriptions/{versionId}/discontinue")
    Prescription discontinue(@PathVariable UUID versionId, JwtAuthenticationToken actor,
                             @RequestHeader(value = "X-Request-Id", required = false) UUID requestId) {
        return orders.discontinue(versionId, actor, correlation(requestId));
    }

    @PostMapping("/api/prescriptions/{versionId}/acknowledgments")
    Prescription.Acknowledgment acknowledge(@PathVariable UUID versionId, JwtAuthenticationToken actor,
                                           @RequestHeader(value = "X-Request-Id", required = false) UUID requestId) {
        return orders.acknowledge(versionId, actor, correlation(requestId));
    }

    /** Which nurses have acknowledged one version, oldest first. */
    @GetMapping("/api/prescriptions/{versionId}/acknowledgments")
    List<Prescription.Acknowledgment> acknowledgments(@PathVariable UUID versionId, JwtAuthenticationToken actor) {
        read(versionId, actor);
        return orders.acknowledgments(versionId);
    }

    @GetMapping("/internal/prescriptions/{versionId}")
    Prescription.Reference reference(@PathVariable UUID versionId, JwtAuthenticationToken actor) {
        var version = orders.reference(versionId, OrderWrites.actorId(actor));
        if (version.status() == Prescription.Status.DRAFT) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription version not found");
        }
        return version;
    }

    private static boolean canReadDrafts(JwtAuthenticationToken actor) {
        return actor.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("orders.issue"));
    }

    private static UUID correlation(UUID requestId) {
        return requestId == null ? UUID.randomUUID() : requestId;
    }
}
