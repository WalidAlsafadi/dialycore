package org.dialycore.scheduling;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class ScheduleModels {
    private ScheduleModels() {}

    static final String PERIOD = "[A-Za-z0-9][A-Za-z0-9_-]{0,39}";

    static String period(String value) {
        return value.toUpperCase(Locale.ROOT);
    }

    record RoomInput(@NotBlank @Size(max = 120) String roomName, @NotNull @Positive Integer machineCapacity) {}
    record OverrideInput(@NotNull LocalDate effectiveDate, @NotNull @Pattern(regexp = PERIOD) String period,
                         @NotNull @Min(0) Integer availableMachines, @NotBlank @Size(max = 500) String reason) {}
    record ScheduleInput(@NotNull UUID patientId, UUID replacesScheduleId, @NotNull LocalDate effectiveFrom,
                         @Size(max = 500) String reason, @NotEmpty @Size(max = 100) List<@NotNull @Valid SlotInput> slots) {}
    record SlotInput(@NotNull UUID roomId, @NotNull @Min(1) @Max(7) Integer dayOfWeek,
                     @NotNull @Pattern(regexp = PERIOD) String period,
                     @NotNull @Positive BigDecimal plannedDurationHours) {}
    record OccurrenceInput(UUID slotId, UUID patientId, UUID roomId, @NotNull LocalDate appointmentDate,
                           @Pattern(regexp = PERIOD) String period) {}
    record RescheduleInput(@NotNull UUID occurrenceId, @NotNull UUID roomId, @NotNull LocalDate appointmentDate,
                           @NotNull @Pattern(regexp = PERIOD) String period, @NotBlank @Size(max = 500) String reason) {}
    record StatusInput(@NotNull Outcome status, @Size(max = 500) String reason) {}
    enum Outcome { ATTENDED, MISSED, CANCELLED }

    record Room(UUID roomId, String roomName, int machineCapacity, boolean isActive) {}
    record CapacityOverride(UUID overrideId, UUID roomId, LocalDate effectiveDate, String period,
                            int availableMachines, String reason, UUID createdByUserId, OffsetDateTime createdAt,
                            boolean capacityConflict) {}
    record Recurrence(UUID scheduleId, UUID patientId, int version, LocalDate effectiveFrom, LocalDate effectiveUntil,
                      String status, UUID createdByUserId, OffsetDateTime createdAt) {}
    record Slot(UUID slotId, UUID scheduleId, UUID roomId, int dayOfWeek, String period,
                BigDecimal plannedDurationHours) {}
    record RecurrenceView(Recurrence schedule, List<Slot> slots) {}
    record Occurrence(UUID occurrenceId, UUID slotId, UUID patientId, UUID roomId, LocalDate appointmentDate,
                      String period, String status) {}
    record ExceptionRecord(UUID exceptionId, UUID occurrenceId, UUID replacementOccurrenceId, String exceptionType,
                           String reason, UUID recordedByUserId, OffsetDateTime recordedAt) {}
}
