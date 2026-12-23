package org.dialycore.laboratory;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

record CultureSusceptibility(UUID susceptibilityId, UUID reportVersionId, String antimicrobialName,
                             String interpretation, BigDecimal micValue, OffsetDateTime createdAt) {
    record Value(@NotBlank @Size(max = 200) String antimicrobialName, @NotNull @Pattern(regexp = "S|I|R") String interpretation,
                 @Digits(integer = 100, fraction = 100) BigDecimal micValue) {}

    boolean matches(Value input) {
        boolean micMatches = micValue == null || input.micValue() == null
                ? micValue == input.micValue() : micValue.compareTo(input.micValue()) == 0;
        return antimicrobialName.equals(input.antimicrobialName()) && interpretation.equals(input.interpretation()) && micMatches;
    }
}
