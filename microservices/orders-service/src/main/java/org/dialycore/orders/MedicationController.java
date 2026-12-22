package org.dialycore.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
class MedicationController {
    private final MedicationCatalog catalog;
    private final MedicationOrders orders;
    private final OrderPatients patients;

    MedicationController(MedicationCatalog catalog, MedicationOrders orders, OrderPatients patients) {
        this.catalog = catalog;
        this.orders = orders;
        this.patients = patients;
    }

    @GetMapping("/api/medications")
    List<MedicationCatalog.Medication> medications(@RequestParam(defaultValue = "") @Size(max = 160) String search,
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit, JwtAuthenticationToken actor) {
        authorizeInactive(includeInactive, actor);
        return catalog.medications(search, includeInactive, limit);
    }

    @GetMapping("/api/medications/variants")
    List<MedicationCatalog.Variant> variants(@RequestParam(defaultValue = "") @Size(max = 160) String search,
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit, JwtAuthenticationToken actor) {
        authorizeInactive(includeInactive, actor);
        return catalog.variants(search, includeInactive, limit);
    }

    @PostMapping("/api/medications")
    ResponseEntity<MedicationCatalog.Medication> submit(@RequestBody @Valid MedicationCatalog.MedicationInput body,
            @RequestHeader("Idempotency-Key") UUID key, JwtAuthenticationToken actor) {
        return ResponseEntity.status(HttpStatus.CREATED).body(catalog.submit(body, key, actor));
    }

    @PostMapping("/api/medications/{id}/variants")
    ResponseEntity<MedicationCatalog.Variant> submitVariant(@PathVariable UUID id,
            @RequestBody @Valid MedicationCatalog.VariantInput body,
            @RequestHeader("Idempotency-Key") UUID key, JwtAuthenticationToken actor) {
        return ResponseEntity.status(HttpStatus.CREATED).body(catalog.submitVariant(id, body, key, actor));
    }

    @PostMapping("/api/medications/{id}/activation")
    MedicationCatalog.Medication medicationActivation(@PathVariable UUID id, @RequestBody @Valid Activation body,
                                                        JwtAuthenticationToken actor) {
        return catalog.setMedicationActive(id, body.active(), actor);
    }

    @PostMapping("/api/medications/variants/{id}/activation")
    MedicationCatalog.Variant variantActivation(@PathVariable UUID id, @RequestBody @Valid Activation body,
                                                 JwtAuthenticationToken actor) {
        return catalog.setVariantActive(id, body.active(), actor);
    }

    @PostMapping("/api/medication-orders")
    ResponseEntity<MedicationOrders.Course> prescribe(@RequestBody @Valid MedicationOrders.Input body,
            @RequestHeader("Idempotency-Key") UUID key, @RequestHeader(HttpHeaders.AUTHORIZATION) String bearer,
            JwtAuthenticationToken actor) {
        patients.verify(body.patientId(), bearer);
        var order = orders.prescribe(body, key, actor);
        return ResponseEntity.created(URI.create("/api/medication-orders/" + order.orderId())).body(order);
    }

    @GetMapping("/api/medication-orders/{id}")
    MedicationOrders.Course read(@PathVariable UUID id) {
        return orders.get(id);
    }

    @GetMapping("/api/medication-orders")
    List<MedicationOrders.Course> byPatient(@RequestParam UUID patientId,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return orders.byPatient(patientId, limit, offset);
    }

    @PostMapping("/api/medication-orders/{id}/discontinue")
    MedicationOrders.Course discontinue(@PathVariable UUID id, @RequestBody @Valid MedicationOrders.Stop body,
                                         JwtAuthenticationToken actor) {
        return orders.discontinue(id, body.reason(), actor);
    }

    @PostMapping("/api/medication-orders/{id}/substitutions")
    ResponseEntity<MedicationOrders.Link> substitute(@PathVariable UUID id, @RequestBody @Valid MedicationOrders.Substitute body,
            @RequestHeader("Idempotency-Key") UUID key, JwtAuthenticationToken actor) {
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.substitute(id, body, key, actor));
    }

    @GetMapping("/api/medication-orders/{id}/substitutions")
    List<MedicationOrders.Link> substitutions(@PathVariable UUID id) {
        return orders.substitutions(id);
    }

    private static void authorizeInactive(boolean requested, JwtAuthenticationToken actor) {
        if (requested && actor.getAuthorities().stream().noneMatch(authority ->
                authority.getAuthority().equals("orders.catalog.submit") ||
                        authority.getAuthority().equals("orders.catalog.approve"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Inactive catalog access requires a catalog permission");
        }
    }

    record Activation(@NotNull Boolean active) {}
}
