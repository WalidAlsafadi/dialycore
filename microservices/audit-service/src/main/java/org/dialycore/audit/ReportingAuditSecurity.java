package org.dialycore.audit;

import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import org.dialycore.security.CurrentStaffFilter;
import org.dialycore.security.ReportingAuditEvent;
import org.dialycore.security.TreatmentWorkload;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("dialycore.reporting.client-certificate")
class ReportingAuditSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain reportingAuditChain(HttpSecurity http, LoadBalancerClient discovery,
            @Value("${dialycore.staff.public-key}") Resource publicKey,
            @Value("${dialycore.reporting.client-certificate}") Resource clientCertificate,
            @Value("${dialycore.workload.tls.port}") int port) throws Exception {
        String trusted;
        try (var input = clientCertificate.getInputStream()) {
            var cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input);
            trusted = TreatmentWorkload.certificateThumbprint(cert).orElseThrow();
        }
        try (var input = publicKey.getInputStream()) {
            var decoder = NimbusJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(input)).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer("dialycore-identity"), new JwtAudienceValidator("dialycore-staff-api")));
            return http.securityMatcher(ReportingAuditEvent.PATH).csrf(csrf -> csrf.disable())
                    .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(access -> access.requestMatchers(HttpMethod.POST, ReportingAuditEvent.PATH)
                            .access((auth, context) -> new AuthorizationDecision(
                                    TreatmentWorkload.securePort(context.getRequest(), port)
                                            && TreatmentWorkload.presentedCertificate(context.getRequest()).filter(trusted::equals).isPresent()
                                            && auth.get() instanceof JwtAuthenticationToken))
                            .anyRequest().denyAll())
                    .addFilterAfter(new CurrentStaffFilter(discovery), BearerTokenAuthenticationFilter.class)
                    .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder))).build();
        }
    }
}
