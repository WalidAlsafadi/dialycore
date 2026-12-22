package org.dialycore.treatment;

import java.io.IOException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Optional;
import java.util.UUID;
import org.dialycore.security.AttendanceEvent;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.WorkloadTlsServer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AttendanceSourceController {
    private final AttendanceDeliveries deliveries;

    AttendanceSourceController(AttendanceDeliveries deliveries) {
        this.deliveries = deliveries;
    }

    @GetMapping(AttendanceEvent.SOURCE_PATH + "/{id}")
    ResponseEntity<AttendanceEvent> event(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(deliveries.event(id));
    }
}

@Configuration(proxyBeanMethods = false)
@Import(WorkloadTlsServer.class)
class AttendanceSourceSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain attendanceSourceChain(HttpSecurity http, @Value("${dialycore.workload.tls.port:0}") int port,
        @Value("${dialycore.scheduling.attendance-client:file:./scheduling-attendance.crt}") Resource schedulingCertificate)
            throws IOException, CertificateException {
        Optional<String> expected = port == 0 ? Optional.empty() : thumbprint(schedulingCertificate);
        return http.securityMatcher(AttendanceEvent.SOURCE_PATH + "/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access.requestMatchers(HttpMethod.GET, AttendanceEvent.SOURCE_PATH + "/*")
                        .access((auth, context) -> new AuthorizationDecision(expected.isPresent()
                                && TreatmentWorkload.securePort(context.getRequest(), port)
                                && expected.equals(TreatmentWorkload.presentedCertificate(context.getRequest()))))
                        .anyRequest().denyAll())
                .build();
    }

    private static Optional<String> thumbprint(Resource certificate) throws IOException, CertificateException {
        try (var input = certificate.getInputStream()) {
            return TreatmentWorkload.certificateThumbprint(
                    (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input));
        }
    }
}
