package org.dialycore.treatment;

import static org.mockito.Mockito.*;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

class AuditDeliveryWorkerTest {
    private final AuditOutbox outbox = mock(AuditOutbox.class);
    private final AuditClient central = mock(AuditClient.class);
    private final AuditDeliveryWorker worker = new AuditDeliveryWorker(outbox, central);
    private final AuditOutbox.Attempt attempt = new AuditOutbox.Attempt(UUID.randomUUID(), UUID.randomUUID(), 1,
            "SHEET_SIGNED", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            OffsetDateTime.parse("2026-12-22T08:00:00Z"), UUID.randomUUID(), 3, null, null, null);

    @BeforeEach
    void leaseEvent() {
        when(outbox.claim()).thenReturn(Optional.of(attempt));
    }

    @Test
    void acknowledgesOnlyAfterCentralDelivery() {
        worker.deliver();
        var ordered = inOrder(central, outbox);
        ordered.verify(central).publish(attempt.event());
        ordered.verify(outbox).published(attempt);
    }

    @Test
    void retriesAnUnavailableOrInvalidAcknowledgment() {
        doThrow(new RestClientException("Acknowledgment unavailable")).when(central).publish(attempt.event());
        worker.deliver();
        verify(outbox).failed(attempt, "DELIVERY_UNAVAILABLE", false);
        verify(outbox, never()).published(any());
    }

    @Test
    void retainsConflictingEventsForReview() {
        doThrow(new HttpClientErrorException(HttpStatus.CONFLICT)).when(central).publish(attempt.event());
        worker.deliver();
        verify(outbox).failed(attempt, "CENTRAL_REJECTED", true);
        verify(outbox, never()).published(any());
    }
}
