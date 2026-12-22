package org.dialycore.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record VascularAccess(UUID accessId, UUID patientId, String accessType, String site, String side, boolean isPrimary,
                      LocalDate establishedDate, LocalDate endedDate, UUID approvedByUserId,
                      UUID createdByUserId, UUID updatedByUserId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {

    void requireUsable(UUID patient, LocalDate sessionDate) {
        if (!patient.equals(patientId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Vascular access belongs to a different patient");
        }
        if (endedDate != null || establishedDate.isAfter(sessionDate)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Vascular access was not eligible for this treatment");
        }
    }

    Snapshot snapshot() {
        return new Snapshot(accessType, site, side, establishedDate, approvedByUserId);
    }

    record Create(@NotNull UUID patientId, @NotBlank @Size(max = 100) String accessType,
                  @NotBlank @Size(max = 120) String site, @NotBlank @Size(max = 80) String side,
                  @NotNull @PastOrPresent LocalDate establishedDate, Boolean isPrimary) {
        boolean primaryRequested() {
            return Boolean.TRUE.equals(isPrimary);
        }
    }
    record End(@NotNull @PastOrPresent LocalDate endedDate) {}
    record Snapshot(String accessType, String site, String side, LocalDate establishedDate, UUID approvedByUserId) {}
}
