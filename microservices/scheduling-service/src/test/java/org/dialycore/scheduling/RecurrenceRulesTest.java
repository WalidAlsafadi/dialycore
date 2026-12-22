package org.dialycore.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.dialycore.scheduling.ScheduleModels.Occurrence;
import org.dialycore.scheduling.ScheduleModels.Slot;
import org.dialycore.scheduling.ScheduleOccurrences.SlotBooking;
import org.springframework.web.server.ResponseStatusException;

class RecurrenceRulesTest {
    private final LocalDate monday = LocalDate.of(2026, 12, 14);
    private final UUID patient = UUID.randomUUID();
    private final UUID room = UUID.randomUUID();

    @Test
    void respectsWeekdayAndExclusiveVersionBoundary() {
        var slot = new SlotBooking(patient, room, "AM", 1, monday, monday.plusWeeks(1));
        assertThat(ScheduleOccurrences.slotApplies(slot, monday)).isTrue();
        assertThat(ScheduleOccurrences.slotApplies(slot, monday.plusDays(1))).isFalse();
        assertThat(ScheduleOccurrences.slotApplies(slot, monday.plusWeeks(1))).isFalse();
        assertThat(ScheduleOccurrences.slotApplies(slot, monday.minusWeeks(1))).isFalse();
    }

    @Test
    void mapsSameDayWithoutGuessingAnAmbiguousPeriodOrAnotherWeekday() {
        var original = slot(1, "AM");
        var existing = new Occurrence(UUID.randomUUID(), original.slotId(), patient, room, monday, "AM", "SCHEDULED");
        var moved = slot(1, "PM");
        var sameTime = slot(1, "AM");
        var wednesday = slot(3, "AM");
        assertThat(RecurringSchedules.replacementSlot(existing, List.of(original), List.of(moved, sameTime)))
                .isEqualTo(sameTime);
        assertThat(RecurringSchedules.replacementSlot(existing, List.of(original), List.of(moved, wednesday)))
                .isEqualTo(moved);
        assertThat(RecurringSchedules.replacementSlot(existing, List.of(original, moved), List.of(moved))).isNull();
        assertThat(RecurringSchedules.replacementSlot(existing, List.of(original), List.of(wednesday))).isNull();
        assertThatThrownBy(() -> RecurringSchedules.replacementSlot(existing,
                List.of(original, moved), List.of(moved, slot(1, "EVENING"))))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ambiguous");
    }

    private Slot slot(int day, String period) {
        return new Slot(UUID.randomUUID(), UUID.randomUUID(), room, day, period, new BigDecimal("4.0"));
    }
}
