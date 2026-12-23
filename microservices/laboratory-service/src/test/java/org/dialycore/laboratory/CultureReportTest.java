package org.dialycore.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CultureReportTest {
    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-12-23T08:12:00.123456Z");

    @Test
    void validatesOnlyApprovedStateAndInterpretationLabels() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String state : List.of("PENDING", "PRELIMINARY", "FINAL")) {
                assertThat(validator.validate(new CultureReport.Value(state, "UNKNOWN", null, TIME, null))).isEmpty();
            }
            assertThat(validator.validate(new CultureReport.Value("CORRECTED", "NEGATIVE", null, TIME, null))).isNotEmpty();
            assertThat(validator.validate(reportWith("EXTRA", null, "UNKNOWN"))).isNotEmpty();
            assertThat(validator.validate(new CultureReport.Correction(reportWith("I", null, "UNKNOWN"), ""))).isNotEmpty();
        }
    }

    @Test
    void replayRequiresSameResultAndSameVersionSpecificSusceptibilities() {
        var version = UUID.randomUUID();
        var report = new CultureReport(version, UUID.randomUUID(), 2, "PRELIMINARY", "UNKNOWN", null,
                TIME, "Synthetic reason", UUID.randomUUID(), TIME);
        var entry = new CultureSusceptibility(UUID.randomUUID(), version, "Synthetic label", "I", null, TIME);
        var detail = new CultureReport.Detail(report, List.of(entry));
        assertThat(detail.matches(reportWith("I", null, "UNKNOWN"), "Synthetic reason")).isTrue();
        assertThat(detail.matches(reportWith("I", null, "NEGATIVE"), "Synthetic reason")).isFalse();
        assertThat(detail.matches(reportWith("R", null, "UNKNOWN"), "Synthetic reason")).isFalse();
        assertThat(detail.matches(reportWith("I", BigDecimal.ONE, "UNKNOWN"), "Synthetic reason")).isFalse();
    }

    private static CultureReport.Value reportWith(String interpretation, BigDecimal mic, String result) {
        return new CultureReport.Value("PRELIMINARY", result, null, TIME,
                List.of(new CultureSusceptibility.Value("Synthetic label", interpretation, mic)));
    }
}
