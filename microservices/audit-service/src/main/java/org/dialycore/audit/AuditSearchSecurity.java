package org.dialycore.audit;

import org.dialycore.security.CurrentStaffFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/** Staff access to the audit history. No role holds {@code audit.read}; it is granted to a named account. */
@Configuration(proxyBeanMethods = false)
class AuditSearchSecurity {
    @Bean
    @Order(2)
    SecurityFilterChain auditSearchChain(HttpSecurity http, LoadBalancerClient discovery,
            @Value("${dialycore.staff.public-key}") Resource publicKey) throws Exception {
        try (var input = publicKey.getInputStream()) {
            var decoder = NimbusJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(input)).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer("dialycore-identity"), new JwtAudienceValidator("dialycore-staff-api")));
            return http.securityMatcher(AuditSearchController.PATH).csrf(csrf -> csrf.disable())
                    .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(access -> access
                            .requestMatchers(HttpMethod.GET, AuditSearchController.PATH).hasAuthority("audit.read")
                            .anyRequest().denyAll())
                    .addFilterAfter(new CurrentStaffFilter(discovery), BearerTokenAuthenticationFilter.class)
                    .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder))).build();
        }
    }
}
