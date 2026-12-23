package org.dialycore.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("staff")
@ConditionalOnProperty(name = "dialycore.reporting.enabled", havingValue = "true")
class ReportingRoutes {
    @Bean
    RouteLocator reportingRoute(RouteLocatorBuilder routes) {
        return routes.routes().route("reporting", route -> route.path("/api/reports/**").uri("lb://reporting-service")).build();
    }
}
