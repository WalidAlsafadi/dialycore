package org.dialycore.treatment;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class AttendanceStatusController {
    private final AttendanceDeliveries deliveries;

    AttendanceStatusController(AttendanceDeliveries deliveries) {
        this.deliveries = deliveries;
    }

    @GetMapping("/api/treatment-sheets/{id}/attendance-delivery")
    ResponseEntity<AttendanceDeliveries.DeliveryStatus> status(@PathVariable UUID id) {
        return ResponseEntity.of(deliveries.status(id));
    }
}
