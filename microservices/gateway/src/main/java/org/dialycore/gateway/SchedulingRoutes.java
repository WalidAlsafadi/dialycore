package org.dialycore.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("scheduling")
class SchedulingRoutes {
    @Bean
    RouteLocator schedulingRoute(RouteLocatorBuilder routes) {
        return routes.routes().route("scheduling", route -> route
                .path("/api/schedule-rooms", "/api/schedule-rooms/**",
                      "/api/recurring-schedules", "/api/recurring-schedules/**",
                      "/api/schedule-occurrences", "/api/schedule-occurrences/**",
                      "/api/schedule-exceptions", "/api/schedule-exceptions/**",
                      "/api/schedule-day")
                .uri("lb://scheduling-service")).build();
    }
}
