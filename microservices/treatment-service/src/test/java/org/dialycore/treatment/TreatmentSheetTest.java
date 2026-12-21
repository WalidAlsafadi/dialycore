package org.dialycore.treatment;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.dialycore.treatment.TreatmentSheet.State.*;

class TreatmentSheetTest {
    @Test
    void distinguishesDraftProgressAndCompletedTiming() {
        var start = OffsetDateTime.parse("2026-07-08T08:00:00Z");
        assertThat(new TreatmentSheet.Update(0, DRAFT, null, null, null, null).validTiming()).isTrue();
        assertThat(new TreatmentSheet.Update(0, DRAFT, start, null, null, null).validTiming()).isFalse();
        assertThat(new TreatmentSheet.Update(0, IN_PROGRESS, start, null, null, null).validTiming()).isTrue();
        assertThat(new TreatmentSheet.Update(0, COMPLETED, start, start, null, null).validTiming()).isFalse();
        assertThat(new TreatmentSheet.Update(0, COMPLETED, start, start.plusHours(4), null, null).validTiming()).isTrue();
    }

    @Test
    void requiresAReasonForEarlyTerminationAndRejectsReversals() {
        var start = OffsetDateTime.parse("2026-07-08T08:00:00Z");
        assertThat(new TreatmentSheet.Update(0, TERMINATED_EARLY, start, start.plusHours(2), " ", null).validTiming()).isFalse();
        assertThat(new TreatmentSheet.Update(0, TERMINATED_EARLY, start, start.plusHours(2), "Synthetic reason", null)
                .validTiming()).isTrue();
        assertThat(DRAFT.canMoveTo(COMPLETED)).isFalse();
        assertThat(IN_PROGRESS.canMoveTo(TERMINATED_EARLY)).isTrue();
        assertThat(TERMINATED_EARLY.canMoveTo(IN_PROGRESS)).isFalse();
    }
}
