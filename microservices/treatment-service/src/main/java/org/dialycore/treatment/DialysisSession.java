package org.dialycore.treatment;

import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.UUID;

record DialysisSession(
        UUID sessionId,
        UUID patientId,
        Kind kind,
        OffsetDateTime plannedStartAt,
        OffsetDateTime startedAt,
        OffsetDateTime endedAt,
        OffsetDateTime createdAt
) {
    enum Kind { PLANNED, PERFORMED }

    record Create(
            @NotNull UUID patientId,
            @NotNull Kind kind,
            OffsetDateTime plannedStartAt,
            OffsetDateTime startedAt,
            OffsetDateTime endedAt
    ) {
        boolean hasValidTiming() {
            return switch (kind) {
                case PLANNED -> plannedStartAt != null && startedAt == null && endedAt == null;
                case PERFORMED -> startedAt != null && endedAt != null && endedAt.isAfter(startedAt);
            };
        }
    }
}
