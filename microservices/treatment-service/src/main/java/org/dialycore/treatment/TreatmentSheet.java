package org.dialycore.treatment;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

record TreatmentSheet(
        UUID sessionId,
        UUID patientId,
        State state,
        OffsetDateTime plannedStartAt,
        OffsetDateTime startedAt,
        OffsetDateTime endedAt,
        String terminationReason,
        Measurements measurements,
        int revision,
        UUID signedBy,
        String signerName,
        OffsetDateTime signedAt,
        UUID prescriptionVersionId,
        PrescribedSettings prescriptionSnapshot,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID scheduleOccurrenceId,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID vascularAccessId,
        @JsonInclude(JsonInclude.Include.NON_NULL) VascularAccess.Snapshot vascularAccessSnapshot
) {
    enum State {
        DRAFT, IN_PROGRESS, COMPLETED, TERMINATED_EARLY;

        boolean canMoveTo(State next) {
            return this == next || switch (this) {
                case DRAFT -> next == IN_PROGRESS;
                case IN_PROGRESS -> next == COMPLETED || next == TERMINATED_EARLY;
                case COMPLETED, TERMINATED_EARLY -> false;
            };
        }

        boolean finished() {
            return this == COMPLETED || this == TERMINATED_EARLY;
        }
    }

    record Create(@NotNull UUID patientId, OffsetDateTime plannedStartAt, UUID scheduleOccurrenceId, UUID vascularAccessId) {}
    record Sign(@NotNull @Min(0) @Max(2147483646) Integer revision) {}

    record Update(
            @NotNull @Min(0) @Max(2147483646) Integer revision,
            @NotNull State state,
            OffsetDateTime startedAt,
            OffsetDateTime endedAt,
            @Size(max = 500) String terminationReason,
            @NotNull @Valid Measurements measurements,
            UUID prescriptionVersionId,
            UUID scheduleOccurrenceId,
            UUID vascularAccessId
    ) {
        Update(Integer revision, State state, OffsetDateTime startedAt, OffsetDateTime endedAt,
               String terminationReason, Measurements measurements) {
            this(revision, state, startedAt, endedAt, terminationReason, measurements, null, null, null);
        }
        boolean validTiming() {
            if (state == State.TERMINATED_EARLY && (terminationReason == null || terminationReason.isBlank())) {
                return false;
            }
            if (state != State.TERMINATED_EARLY && terminationReason != null && !terminationReason.isBlank()) {
                return false;
            }
            return switch (state) {
                case DRAFT -> startedAt == null && endedAt == null;
                case IN_PROGRESS -> startedAt != null && endedAt == null;
                case COMPLETED, TERMINATED_EARLY -> startedAt != null && endedAt != null && endedAt.isAfter(startedAt);
            };
        }
    }

    record PrescribedSettings(BigDecimal dryWeightKg, BigDecimal orderedDurationHours, Integer frequencyPerWeek,
                              Integer bloodFlowMlMin, Integer dialysateFlowMlMin, String dialyzerType,
                              String anticoagulationPlan, String notes) {}

    record Measurements(
            @Size(max = 100) String heparinType,
            @Size(max = 100) String anticoagulantDose,
            @Size(max = 120) String accessSite,
            @Size(max = 40) String needleSize,
            @PositiveOrZero BigDecimal weightBeforeKg,
            @PositiveOrZero BigDecimal weightAfterKg,
            @PositiveOrZero BigDecimal targetWeightKg,
            @PositiveOrZero Integer bpBeforeSys,
            @PositiveOrZero Integer bpBeforeDia,
            @PositiveOrZero Integer bpAfterSys,
            @PositiveOrZero Integer bpAfterDia,
            @PositiveOrZero BigDecimal ufr,
            @PositiveOrZero Integer bloodFlowMlMin,
            Integer venPressure,
            Integer tmp,
            Boolean anticoagulationUsed,
            Boolean erythropoietin,
            Boolean venofer,
            @Size(max = 4000) String medicationDuringDialysis,
            @Size(max = 4000) String notes,
            Boolean bloodTransfusion,
            @Size(max = 20) String bloodTransfusionRh,
            @PositiveOrZero BigDecimal bloodTransfusionAmount,
            @Size(max = 100) String bloodTransfusionUnitType
    ) {}
}
