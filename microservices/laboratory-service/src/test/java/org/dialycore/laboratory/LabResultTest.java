package org.dialycore.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LabResultTest {
    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-12-20T11:00:00.123456Z");

    @Test
    void qualitativeValuesRemainDistinctDuringRepeatMatching() {
        var result = result(null, "UNKNOWN");
        assertThat(result.matches(value("UNKNOWN", "PRELIMINARY"), "Synthetic correction")).isTrue();
        assertThat(result.matches(value("NEGATIVE", "PRELIMINARY"), "Synthetic correction")).isFalse();
        assertThat(result.matches(value(null, "PRELIMINARY"), "Synthetic correction")).isFalse();
    }

    @Test
    void numericReplayUsesValueAndDatabaseTimePrecision() {
        var result = result(new BigDecimal("12.500"), null);
        var input = new LabResult.Value(new BigDecimal("12.5"), null, null, "PRELIMINARY",
                OffsetDateTime.parse("2026-12-20T13:00:00.123456789+02:00"));
        assertThat(result.matches(input, "Synthetic correction")).isTrue();
        assertThat(result.matches(input, "Different correction")).isFalse();
    }

    @Test
    void acceptsOnlyReportStatesNamedInTheContract() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(value(null, "PENDING"))).isEmpty();
            assertThat(validator.validate(value("UNKNOWN", "PRELIMINARY"))).isEmpty();
            assertThat(validator.validate(value("NEGATIVE", "FINAL"))).isEmpty();
            assertThat(validator.validate(value("NEGATIVE", "CORRECTED"))).isNotEmpty();
            assertThat(validator.validate(new LabResult.Correction(value(null, "FINAL"), " "))).isNotEmpty();
        }
    }

    private static LabResult.Value value(String qualitative, String status) {
        return new LabResult.Value(null, qualitative, null, status, TIME);
    }

    private static LabResult result(BigDecimal numeric, String qualitative) {
        return new LabResult(UUID.randomUUID(), UUID.randomUUID(), 2, numeric, qualitative, null,
                "PRELIMINARY", TIME, "Synthetic correction", UUID.randomUUID(), TIME);
    }
}
