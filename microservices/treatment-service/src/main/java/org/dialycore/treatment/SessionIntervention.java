package org.dialycore.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

record SessionIntervention(UUID interventionId, UUID sessionId, UUID complicationId, String interventionType,
                           String description, String patientResponse, OffsetDateTime performedAt,
                           UUID performedByUserId, OffsetDateTime createdAt) {
    record Create(UUID complicationId, @NotBlank @Size(max = 200) String interventionType,
                  @NotBlank @Size(max = 4000) String description, @Size(max = 4000) String patientResponse,
                  @NotNull OffsetDateTime performedAt) {
        Create {
            if (performedAt != null) performedAt = performedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }
}
