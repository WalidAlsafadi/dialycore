package org.dialycore.patient;

import static org.dialycore.patient.PatientAudit.actorId;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lifecycle statuses for one page of the patient list, under the same permission and read audit as one status. */
@RestController
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class PatientStatusController {
    private final PatientLifecycle lifecycle;

    PatientStatusController(PatientLifecycle lifecycle) {
        this.lifecycle = lifecycle;
    }

    @GetMapping("/api/patients/statuses")
    List<PatientLifecycle.StatusView> statuses(@RequestParam("id") @Size(min = 1, max = 100) List<UUID> ids,
                                               @AuthenticationPrincipal Jwt principal) {
        return lifecycle.readAll(ids, actorId(principal));
    }
}
