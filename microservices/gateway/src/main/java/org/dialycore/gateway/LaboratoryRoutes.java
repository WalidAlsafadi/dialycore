package org.dialycore.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("staff & laboratory")
class LaboratoryRoutes {
    @Bean
    RouteLocator laboratoryRoute(RouteLocatorBuilder routes) {
        return routes.routes().route("laboratory-investigations", route -> route
                .path("/api/lab-investigations", "/api/lab-investigations/**",
                        "/api/viral-serologies", "/api/viral-serologies/**", "/api/lab-cultures", "/api/lab-cultures/**")
                .uri("lb://laboratory-service")).build();
    }
}
