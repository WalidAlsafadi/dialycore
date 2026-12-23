package org.dialycore.laboratory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;

record CultureReport(UUID versionId, UUID cultureId, int versionNumber, String reportStatus, String cultureResult,
                     String organism, OffsetDateTime reportedAt, String correctionReason,
                     UUID recordedByUserId, OffsetDateTime createdAt) {
    record Value(@NotNull @Pattern(regexp = "PENDING|PRELIMINARY|FINAL") String reportStatus,
                 @NotBlank @Size(max = 2000) String cultureResult, @Size(max = 200) @Pattern(regexp = "(?s).*\\S.*") String organism,
                 @NotNull OffsetDateTime reportedAt,
                 @Size(max = 100) List<CultureSusceptibility.@NotNull @Valid Value> susceptibilities) {
        Value {
            if (reportedAt != null) reportedAt = reportedAt.truncatedTo(ChronoUnit.MICROS);
            if (susceptibilities == null) susceptibilities = List.of();
        }
    }

    record Correction(@NotNull @Valid Value report, @NotBlank @Size(max = 2000) String correctionReason) {}

    record Detail(CultureReport report, List<CultureSusceptibility> susceptibilities) {
        boolean matches(Value input, String reason) {
            return report.reportStatus().equals(input.reportStatus()) && report.cultureResult().equals(input.cultureResult())
                    && Objects.equals(report.organism(), input.organism()) && report.reportedAt().isEqual(input.reportedAt())
                    && Objects.equals(report.correctionReason(), reason) && susceptibilities.size() == input.susceptibilities().size()
                    && IntStream.range(0, susceptibilities.size())
                            .allMatch(index -> susceptibilities.get(index).matches(input.susceptibilities().get(index)));
        }
    }
}
