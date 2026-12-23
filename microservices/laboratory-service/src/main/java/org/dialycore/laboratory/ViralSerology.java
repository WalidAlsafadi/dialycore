package org.dialycore.laboratory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

record ViralSerology(UUID serologyId, UUID patientId, String testMarker, OffsetDateTime collectedAt,
                     String laboratoryName, UUID createdByUserId, OffsetDateTime createdAt) {
    record Create(@NotNull UUID patientId, @NotNull @Pattern(regexp = "HBsAg|anti-HCV|HIV") String testMarker,
                  @NotNull OffsetDateTime collectedAt, @NotBlank @Size(max = 200) String laboratoryName) {
        Create {
            if (collectedAt != null) collectedAt = collectedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    boolean matches(Create input) {
        return patientId.equals(input.patientId()) && testMarker.equals(input.testMarker())
                && collectedAt.isEqual(input.collectedAt()) && laboratoryName.equals(input.laboratoryName());
    }
}
