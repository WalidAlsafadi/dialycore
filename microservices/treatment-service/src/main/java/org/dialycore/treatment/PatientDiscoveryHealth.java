package org.dialycore.treatment;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.stereotype.Component;

@Component
class PatientDiscoveryHealth implements HealthIndicator {
    private final DiscoveryClient discovery;

    PatientDiscoveryHealth(DiscoveryClient discovery) {
        this.discovery = discovery;
    }

    @Override
    public Health health() {
        return discovery.getInstances("patient-service").isEmpty() ? Health.outOfService().build() : Health.up().build();
    }
}
