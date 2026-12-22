package org.dialycore.audit;

import java.time.Clock;
import org.dialycore.security.TreatmentAuditEvent;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.WorkloadTlsServer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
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
class AuditSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http,
            @Value("${dialycore.staff.public-key}") Resource publicKey,
            @Value("${dialycore.workload.tls.port}") int port) throws Exception {
        try (var key = publicKey.getInputStream()) {
            var decoder = TreatmentWorkload.decoder(RsaKeyConverters.x509().convert(key), Clock.systemUTC(),
                    TreatmentWorkload.AUDIT_SCOPE);
            return http.csrf(csrf -> csrf.disable())
                    .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(access -> access
                            .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                            .requestMatchers(HttpMethod.POST, TreatmentAuditEvent.PATH)
                            .access((auth, context) -> new AuthorizationDecision(
                                    TreatmentWorkload.securePort(context.getRequest(), port)
                                            && auth.get() instanceof JwtAuthenticationToken))
                            .anyRequest().denyAll())
                    .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder)))
                    .build();
        }
    }
}
