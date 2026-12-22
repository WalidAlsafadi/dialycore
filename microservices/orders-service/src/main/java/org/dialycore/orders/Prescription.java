package org.dialycore.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

record Prescription(UUID versionId, UUID prescriptionId, UUID patientId, int versionNumber, Status status,
                    Settings settings, UUID issuedByUserId, OffsetDateTime issuedAt, OffsetDateTime createdAt) {
    enum Status { DRAFT, ISSUED, SUPERSEDED, DISCONTINUED }

    record Settings(@Positive BigDecimal dryWeightKg,
                    @Positive BigDecimal orderedDurationHours,
                    @Positive Integer frequencyPerWeek,
                    @Positive Integer bloodFlowMlMin,
                    @Positive Integer dialysateFlowMlMin,
                    @Size(max = 120) String dialyzerType,
                    @Size(max = 1000) String anticoagulationPlan,
                    @Size(max = 4000) String notes) {}

    record Draft(@NotNull UUID patientId, UUID prescriptionId, @NotNull @Valid Settings settings) {}
    record Acknowledgment(UUID acknowledgmentId, UUID versionId, UUID nurseUserId, OffsetDateTime acknowledgedAt) {}
    record Reference(UUID versionId, UUID patientId, Status status, boolean acknowledgedByCaller, Settings settings) {}
}
