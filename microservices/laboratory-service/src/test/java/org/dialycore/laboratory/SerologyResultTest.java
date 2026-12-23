package org.dialycore.laboratory;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SerologyResultTest {
    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-12-23T08:00:00.123456Z");

    @Test
    void requiresAnIndividualApprovedMarker() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            UUID patient = UUID.randomUUID();
            for (String marker : new String[]{"HBsAg", "anti-HCV", "HIV"}) {
                assertThat(validator.validate(new ViralSerology.Create(patient, marker, TIME, "Synthetic lab"))).isEmpty();
            }
            assertThat(validator.validate(new ViralSerology.Create(patient, "Combined panel", TIME, "Synthetic lab")))
                    .isNotEmpty();
        }
    }

    @Test
    void preservesUnknownAndDoesNotReplayItAsNegative() {
        var unknown = new SerologyResult(UUID.randomUUID(), UUID.randomUUID(), 1, "UNKNOWN",
                TIME, null, UUID.randomUUID(), TIME);
        assertThat(unknown.matches(new SerologyResult.Value("UNKNOWN", TIME), null)).isTrue();
        assertThat(unknown.matches(new SerologyResult.Value("NEGATIVE", TIME), null)).isFalse();
    }
}
