package org.dialycore.treatment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.server.ResponseStatusException;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "dialycore.scheduling.attendance-enabled", havingValue = "true")
class AttendanceWorker {
    private final AttendanceDeliveries deliveries;
    private final SchedulingOccurrenceClient scheduling;

    AttendanceWorker(AttendanceDeliveries deliveries, SchedulingOccurrenceClient scheduling) {
        this.deliveries = deliveries;
        this.scheduling = scheduling;
    }

    @Scheduled(fixedDelayString = "${dialycore.scheduling.attendance-poll-ms:1000}")
    void deliver() {
        deliveries.claim().ifPresent(this::deliver);
    }

    private void deliver(AttendanceDeliveries.Attempt attempt) {
        try {
            var receipt = scheduling.confirm(attempt.event());
            switch (receipt.outcome()) {
                case CONFIRMED -> deliveries.finish(attempt, "DELIVERED", null);
                case CONFLICT -> deliveries.finish(attempt, "CONFLICT", receipt.reason());
            }
        } catch (ResponseStatusException unavailable) {
            deliveries.retry(attempt);
        }
    }
}
