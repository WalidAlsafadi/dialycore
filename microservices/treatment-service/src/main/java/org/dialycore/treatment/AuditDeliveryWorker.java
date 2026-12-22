package org.dialycore.treatment;

import org.dialycore.security.TreatmentAuditEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "dialycore.audit.delivery-enabled", havingValue = "true")
class AuditDeliveryWorker {
    private final AuditOutbox outbox;
    private final AuditClient audit;

    AuditDeliveryWorker(AuditOutbox outbox, AuditClient audit) {
        this.outbox = outbox;
        this.audit = audit;
    }

    @Scheduled(fixedDelayString = "${dialycore.audit.poll-ms:1000}")
    void deliver() {
        outbox.claim().ifPresent(this::deliver);
    }

    private void deliver(AuditOutbox.Attempt attempt) {
        TreatmentAuditEvent event;
        try {
            event = attempt.event();
        } catch (IllegalArgumentException unsupported) {
            outbox.failed(attempt, "INVALID_LOCAL_EVENT", true);
            return;
        }
        if (!event.valid()) {
            outbox.failed(attempt, "INVALID_LOCAL_EVENT", true);
            return;
        }
        try {
            audit.publish(event);
        } catch (HttpClientErrorException rejection) {
            int status = rejection.getStatusCode().value();
            boolean invalid = status == 400 || status == 409 || status == 413 || status == 422;
            outbox.failed(attempt, invalid ? "CENTRAL_REJECTED" : "DELIVERY_UNAVAILABLE", invalid);
            return;
        } catch (RestClientException unavailable) {
            outbox.failed(attempt, "DELIVERY_UNAVAILABLE", false);
            return;
        }
        outbox.published(attempt);
    }
}
