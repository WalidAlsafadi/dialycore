package org.dialycore.laboratory;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

record LabInvestigation(UUID investigationId, UUID patientId, String testCode, String testName, String specimen,
                        OffsetDateTime collectedAt, String laboratoryName, UUID createdByUserId, OffsetDateTime createdAt) {
    record Create(@NotNull UUID patientId, @NotBlank @Size(max = 100) String testCode,
                  @NotBlank @Size(max = 200) String testName, @NotBlank @Size(max = 200) String specimen,
                  @NotNull OffsetDateTime collectedAt, @NotBlank @Size(max = 200) String laboratoryName) {
        Create {
            if (collectedAt != null) collectedAt = collectedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    boolean matches(Create input) {
        return patientId.equals(input.patientId()) && testCode.equals(input.testCode()) && testName.equals(input.testName())
                && specimen.equals(input.specimen()) && collectedAt.isEqual(input.collectedAt())
                && laboratoryName.equals(input.laboratoryName());
    }
}
