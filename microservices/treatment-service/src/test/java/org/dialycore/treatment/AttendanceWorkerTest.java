package org.dialycore.treatment;

import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;
import org.dialycore.security.AttendanceEvent;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AttendanceWorkerTest {
    private final AttendanceDeliveries deliveries = mock(AttendanceDeliveries.class);
    private final SchedulingOccurrenceClient scheduling = mock(SchedulingOccurrenceClient.class);
    private final AttendanceWorker worker = new AttendanceWorker(deliveries, scheduling);
    private final AttendanceEvent event = new AttendanceEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID());
    private final AttendanceDeliveries.Attempt attempt = new AttendanceDeliveries.Attempt(event, 1);

    @Test
    void acknowledgesConfirmedDelivery() {
        when(deliveries.claim()).thenReturn(Optional.of(attempt));
        when(scheduling.confirm(event)).thenReturn(new AttendanceEvent.Result(event.eventId(), AttendanceEvent.Outcome.CONFIRMED, null));
        worker.deliver();
        verify(deliveries).finish(attempt, "DELIVERED", null);
        verify(deliveries, never()).retry(any());
    }

    @Test
    void preservesTerminalConflictForStaff() {
        when(deliveries.claim()).thenReturn(Optional.of(attempt));
        when(scheduling.confirm(event)).thenReturn(new AttendanceEvent.Result(event.eventId(),
                AttendanceEvent.Outcome.CONFLICT, "OCCURRENCE_CANCELLED"));
        worker.deliver();
        verify(deliveries).finish(attempt, "CONFLICT", "OCCURRENCE_CANCELLED");
        verify(deliveries, never()).retry(any());
    }

    @Test
    void retriesUnavailableSchedulingWithoutAcknowledging() {
        when(deliveries.claim()).thenReturn(Optional.of(attempt));
        when(scheduling.confirm(event)).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        worker.deliver();
        verify(deliveries).retry(attempt);
        verify(deliveries, never()).finish(any(), any(), any());
    }
}
