package org.dialycore.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

record Patient(
        UUID patientId,
        String firstName,
        String middleName,
        String lastName,
        LocalDate dateOfBirth,
        Gender gender,
        String hospitalPatientNumber,
        String governmentId,
        String bloodGroup,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    private static final String NAME = "[\\p{L}\\p{M}][\\p{L}\\p{M} .?'-]*";

    enum Gender { FEMALE, MALE, OTHER, UNKNOWN }

    record Create(
            @NotBlank @Size(max = 80) @Pattern(regexp = NAME) String firstName,
            @Size(max = 80) @Pattern(regexp = NAME) String middleName,
            @NotBlank @Size(max = 80) @Pattern(regexp = NAME) String lastName,
            @NotNull @Past LocalDate dateOfBirth,
            @NotNull Gender gender,
            @NotBlank @Pattern(regexp = "DEMO-HOSP-[0-9]{6}") String hospitalPatientNumber,
            @NotBlank @Pattern(regexp = "DEMO-GOV-[0-9]{8}") String governmentId,
            @Pattern(regexp = "(A|B|AB|O)[+-]") String bloodGroup
    ) {}

    record Reference(UUID patientId, String hospitalPatientNumber, String status) {}
}
