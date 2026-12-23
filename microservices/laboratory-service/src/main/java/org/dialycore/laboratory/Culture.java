package org.dialycore.laboratory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

record Culture(UUID cultureId, UUID patientId, UUID sessionId, String specimen, OffsetDateTime collectedAt,
               String laboratoryName, UUID createdByUserId, OffsetDateTime createdAt) {
    record Create(@NotNull UUID patientId, UUID sessionId, @NotBlank @Size(max = 200) String specimen,
                  @NotNull OffsetDateTime collectedAt, @NotBlank @Size(max = 200) String laboratoryName) {
        Create {
            if (collectedAt != null) collectedAt = collectedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    boolean matches(Create input) {
        return patientId.equals(input.patientId()) && Objects.equals(sessionId, input.sessionId())
                && specimen.equals(input.specimen()) && collectedAt.isEqual(input.collectedAt())
                && laboratoryName.equals(input.laboratoryName());
    }
}
