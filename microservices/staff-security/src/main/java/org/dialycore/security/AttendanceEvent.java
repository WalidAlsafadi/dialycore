package org.dialycore.security;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AttendanceEvent(@NotNull UUID eventId, @NotNull UUID occurrenceId, @NotNull UUID patientId,
                              @NotNull UUID treatmentSessionId, @NotNull UUID nurseId) {
    public static final String CONFIRM_PATH = "/internal/attendance-confirmations";
    public static final String SOURCE_PATH = "/internal/treatment-attendance-events";

    public record Result(UUID eventId, Outcome outcome, String reason) {}
    public enum Outcome { CONFIRMED, CONFLICT }
}
