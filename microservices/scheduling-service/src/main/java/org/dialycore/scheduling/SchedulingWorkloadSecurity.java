package org.dialycore.scheduling;

import java.io.IOException;
import java.time.Clock;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.WorkloadTlsServer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Import(WorkloadTlsServer.class)
class SchedulingWorkloadSecurity {
    static final String LOOKUP = "/internal/schedule-occurrences";

    @Bean
    @Order(1)
    SecurityFilterChain schedulingLookupFilterChain(HttpSecurity http,
            @Value("${dialycore.staff.public-key:file:./identity-public.pem}") Resource signingKey,
            @Value("${dialycore.workload.tls.port:0}") int port, Clock clock) throws IOException {
        try (var key = signingKey.getInputStream()) {
            var decoder = TreatmentWorkload.decoder(RsaKeyConverters.x509().convert(key), clock);
            return http.securityMatcher(LOOKUP + "/**")
                    .csrf(csrf -> csrf.disable())
                    .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(access -> access.requestMatchers(HttpMethod.GET, LOOKUP + "/*")
                            .access((auth, context) -> new AuthorizationDecision(
                                    TreatmentWorkload.securePort(context.getRequest(), port)
                                            && auth.get() instanceof JwtAuthenticationToken))
                            .anyRequest().denyAll())
                    .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder)))
                    .build();
        }
    }
}
