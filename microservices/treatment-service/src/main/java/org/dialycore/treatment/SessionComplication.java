package org.dialycore.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

record SessionComplication(UUID complicationId, UUID sessionId, String complicationType, String severity,
                           String outcome, OffsetDateTime occurredAt, UUID recordedByUserId, OffsetDateTime createdAt) {
    record Create(@NotBlank @Size(max = 200) String complicationType, @NotBlank @Size(max = 200) String severity,
                  @Size(max = 4000) String outcome, @NotNull OffsetDateTime occurredAt) {
        Create {
            if (occurredAt != null) occurredAt = occurredAt.truncatedTo(ChronoUnit.MICROS);
        }
    }
}
