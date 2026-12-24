package org.dialycore.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("staff")
@ConditionalOnProperty(name = "dialycore.audit.enabled", havingValue = "true")
class AuditRoutes {
    @Bean
    RouteLocator auditRoute(RouteLocatorBuilder routes) {
        // Only the read path is public. Ingestion stays on the mutual TLS port and is not routed.
        return routes.routes().route("audit-events",
                route -> route.path("/api/audit/events").uri("lb://audit-service")).build();
    }
}
