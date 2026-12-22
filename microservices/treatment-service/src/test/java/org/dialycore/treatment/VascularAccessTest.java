package org.dialycore.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class VascularAccessTest {
    private final UUID patient = UUID.randomUUID();
    private final UUID actor = UUID.randomUUID();
    private final LocalDate established = LocalDate.of(2020, 1, 1);

    @Test
    void acceptsAnEstablishedSecondaryAccessAndSnapshotsTheDocumentedDetails() {
        var access = access(null);
        access.requireUsable(patient, established);
        assertThat(access.snapshot()).isEqualTo(new VascularAccess.Snapshot(
                "Synthetic type", "Synthetic site", "Synthetic side", established, actor));
    }

    @Test
    void rejectsAReferenceFromADifferentPatient() {
        assertThatThrownBy(() -> access(null).requireUsable(UUID.randomUUID(), established))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(error.getReason()).contains("different patient");
                });
    }

    @Test
    void rejectsEndedAndNotYetEstablishedAccesses() {
        assertThatThrownBy(() -> access(established).requireUsable(patient, established.plusDays(1)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThatThrownBy(() -> access(null).requireUsable(patient, established.minusDays(1)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
    }

    private VascularAccess access(LocalDate ended) {
        var recordedAt = OffsetDateTime.parse("2020-01-01T00:00:00Z");
        return new VascularAccess(UUID.randomUUID(), patient, "Synthetic type", "Synthetic site", "Synthetic side",
                false, established, ended, actor, actor, actor, recordedAt, recordedAt);
    }
}
