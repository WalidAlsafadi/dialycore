package org.dialycore.laboratory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

record SerologyResult(UUID versionId, UUID serologyId, int versionNumber, String result,
                      OffsetDateTime reportedAt, String correctionReason, UUID recordedByUserId, OffsetDateTime createdAt) {
    record Value(@NotBlank @Size(max = 2000) String result, @NotNull OffsetDateTime reportedAt) {
        Value {
            if (reportedAt != null) reportedAt = reportedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    record Correction(@NotNull @Valid Value result, @NotBlank @Size(max = 2000) String correctionReason) {}

    boolean matches(Value input, String reason) {
        return result.equals(input.result()) && reportedAt.isEqual(input.reportedAt()) && Objects.equals(correctionReason, reason);
    }
}
