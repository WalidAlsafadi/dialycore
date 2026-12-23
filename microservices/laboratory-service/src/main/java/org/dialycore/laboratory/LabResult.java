package org.dialycore.laboratory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

record LabResult(UUID versionId, UUID investigationId, int versionNumber, BigDecimal numericResult,
                 String qualitativeResult, String unit, String resultStatus, OffsetDateTime reportedAt,
                 String correctionReason, UUID recordedByUserId, OffsetDateTime createdAt) {
    record Value(@Digits(integer = 100, fraction = 100) BigDecimal numericResult,
                 @Size(max = 2000) @Pattern(regexp = "(?s).*\\S.*") String qualitativeResult,
                 @Size(max = 80) @Pattern(regexp = "(?s).*\\S.*") String unit,
                 @NotNull @Pattern(regexp = "PENDING|PRELIMINARY|FINAL") String resultStatus,
                 @NotNull OffsetDateTime reportedAt) {
        Value {
            if (reportedAt != null) reportedAt = reportedAt.truncatedTo(ChronoUnit.MICROS);
        }
    }

    record Correction(@NotNull @Valid Value result, @NotBlank @Size(max = 2000) String correctionReason) {}

    boolean matches(Value input, String reason) {
        boolean numericMatches = numericResult == null || input.numericResult() == null
                ? numericResult == input.numericResult() : numericResult.compareTo(input.numericResult()) == 0;
        return numericMatches && Objects.equals(qualitativeResult, input.qualitativeResult())
                && Objects.equals(unit, input.unit()) && resultStatus.equals(input.resultStatus())
                && reportedAt.isEqual(input.reportedAt()) && Objects.equals(correctionReason, reason);
    }
}
