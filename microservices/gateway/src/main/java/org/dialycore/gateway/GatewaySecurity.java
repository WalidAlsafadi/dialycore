package org.dialycore.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
class GatewaySecurity {
    @Bean
    SecurityWebFilterChain gatewayFilterChain(
            ServerHttpSecurity http,
            @Value("${dialycore.staff.enabled:false}") boolean enabled,
            @Value("${dialycore.staff.public-key:file:./identity-public.pem}") Resource publicKey
    ) throws IOException {
        http.csrf(csrf -> csrf.disable()).securityContextRepository(NoOpServerSecurityContextRepository.getInstance());
        if (!enabled) {
            return http.authorizeExchange(requests -> requests.anyExchange().permitAll()).build();
        }

        NimbusReactiveJwtDecoder decoder;
        try (var input = publicKey.getInputStream()) {
            decoder = NimbusReactiveJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(input)).build();
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer("dialycore-identity"),
                new JwtAudienceValidator("dialycore-staff-api")));
        return http.oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtDecoder(decoder)))
                .authorizeExchange(requests -> requests
                        .pathMatchers("/api/patients", "/api/patients/**",
                                "/api/dialysis-sessions", "/api/dialysis-sessions/**",
                                "/api/treatment-sheets", "/api/treatment-sheets/**",
                                "/api/vascular-accesses", "/api/vascular-accesses/**",
                                "/api/lab-investigations", "/api/lab-investigations/**",
                                "/api/viral-serologies", "/api/viral-serologies/**",
                                "/api/lab-cultures", "/api/lab-cultures/**",
                                "/api/reports/**", "/api/audit/**",
                                "/api/prescriptions", "/api/prescriptions/**",
                                "/api/medications", "/api/medications/**",
                                "/api/schedule-rooms", "/api/schedule-rooms/**",
                                "/api/recurring-schedules", "/api/recurring-schedules/**",
                                "/api/schedule-occurrences", "/api/schedule-occurrences/**",
                                "/api/schedule-exceptions", "/api/schedule-exceptions/**",
                                "/api/schedule-day",
                                "/api/medication-orders", "/api/medication-orders/**").authenticated()
                        .anyExchange().permitAll())
                .build();
    }
}
