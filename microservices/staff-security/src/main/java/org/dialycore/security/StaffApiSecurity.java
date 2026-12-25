package org.dialycore.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
public class StaffApiSecurity {

    @Bean
    SecurityFilterChain staffApiFilterChain(
            HttpSecurity http,
            @Value("${dialycore.staff.enabled:false}") boolean enabled,
            @Value("${dialycore.staff.public-key:file:./identity-public.pem}") Resource publicKey,
            ObjectProvider<LoadBalancerClient> loadBalancer
    ) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!enabled) {
            return http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
        }

        NimbusJwtDecoder decoder;
        try (var input = publicKey.getInputStream()) {
            decoder = NimbusJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(input)).build();
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer("dialycore-identity"),
                new JwtAudienceValidator("dialycore-staff-api")));
        return http.oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder)))
                .addFilterAfter(new CurrentStaffFilter(loadBalancer.getObject()), BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/reports/patients/*", "/api/reports/patients/*/history/*/*")
                        .hasAuthority("reporting.patient.read")
                        .requestMatchers(HttpMethod.POST, "/api/reports/patients/*/print")
                        .access(AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAuthority("reporting.patient.read"),
                                AuthorityAuthorizationManager.hasAuthority("reporting.export")))
                        .requestMatchers(HttpMethod.GET, "/api/reports/unit/monthly/*")
                        .hasAuthority("reporting.unit.read")
                        .requestMatchers(HttpMethod.POST, "/api/reports/unit/monthly/*/print")
                        .access(AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAuthority("reporting.unit.read"),
                                AuthorityAuthorizationManager.hasAuthority("reporting.export")))
                        .requestMatchers(HttpMethod.GET, "/internal/reporting/scheduling/monthly/*")
                        .access(AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAuthority("reporting.unit.read"),
                                AuthorityAuthorizationManager.hasAuthority("scheduling.read")))
                        .requestMatchers(HttpMethod.GET, "/internal/reporting/treatment/monthly/*")
                        .access(AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasAuthority("reporting.unit.read"),
                                AuthorityAuthorizationManager.hasAuthority("treatment.read")))
                        .requestMatchers(HttpMethod.GET, "/api/lab-investigations", "/api/lab-investigations/*",
                                "/api/lab-investigations/*/results", "/api/lab-investigations/*/results/*")
                        .hasAuthority("laboratory.read")
                        .requestMatchers(HttpMethod.POST, "/api/lab-investigations", "/api/lab-investigations/*/results")
                        .hasAuthority("laboratory.create")
                        .requestMatchers(HttpMethod.POST, "/api/lab-investigations/*/results/*/corrections")
                        .hasAuthority("laboratory.correct")
                        .requestMatchers(HttpMethod.GET, "/api/viral-serologies", "/api/viral-serologies/*",
                                "/api/viral-serologies/*/results", "/api/viral-serologies/*/results/*")
                        .hasAuthority("laboratory.serology.read")
                        .requestMatchers(HttpMethod.POST, "/api/viral-serologies", "/api/viral-serologies/*/results")
                        .hasAuthority("laboratory.serology.create")
                        .requestMatchers(HttpMethod.POST, "/api/viral-serologies/*/results/*/corrections")
                        .hasAuthority("laboratory.serology.correct")
                        .requestMatchers(HttpMethod.GET, "/api/lab-cultures", "/api/lab-cultures/*",
                                "/api/lab-cultures/*/reports", "/api/lab-cultures/*/reports/*")
                        .hasAuthority("laboratory.culture.read")
                        .requestMatchers(HttpMethod.POST, "/api/lab-cultures", "/api/lab-cultures/*/reports")
                        .hasAuthority("laboratory.culture.create")
                        .requestMatchers(HttpMethod.GET, "/internal/treatment-sheets/*/laboratory-reference")
                        .hasAuthority("laboratory.culture.create")
                        .requestMatchers(HttpMethod.POST, "/api/lab-cultures/*/reports/*/corrections")
                        .hasAuthority("laboratory.culture.correct")
                        .requestMatchers(HttpMethod.GET, "/api/schedule-rooms", "/api/schedule-rooms/*",
                                "/api/schedule-rooms/*/capacity-overrides", "/api/recurring-schedules",
                                "/api/recurring-schedules/*", "/api/schedule-occurrences", "/api/schedule-occurrences/*",
                                "/api/schedule-exceptions", "/api/schedule-exceptions/*",
                                "/api/schedule-day")
                        .hasAuthority("scheduling.read")
                        .requestMatchers(HttpMethod.POST, "/api/schedule-rooms", "/api/schedule-rooms/*/capacity-overrides")
                        .hasAuthority("scheduling.resources")
                        .requestMatchers(HttpMethod.POST, "/api/recurring-schedules", "/api/schedule-occurrences",
                                "/api/schedule-exceptions").hasAuthority("scheduling.book")
                        .requestMatchers(HttpMethod.PATCH, "/api/schedule-occurrences/*/status")
                        .hasAuthority("scheduling.outcomes")
                        .requestMatchers(HttpMethod.GET, "/api/prescriptions", "/api/prescriptions/*",
                                "/api/prescriptions/*/acknowledgments", "/internal/prescriptions/*")
                        .hasAuthority("orders.read")
                        .requestMatchers(HttpMethod.GET, "/api/medications", "/api/medications/variants")
                        .hasAnyAuthority("orders.read", "orders.catalog.submit", "orders.catalog.approve")
                        .requestMatchers(HttpMethod.GET, "/api/medication-orders", "/api/medication-orders/*",
                                "/api/medication-orders/*/substitutions")
                        .hasAuthority("orders.read")
                        .requestMatchers(HttpMethod.POST, "/api/medications", "/api/medications/*/variants")
                        .hasAuthority("orders.catalog.submit")
                        .requestMatchers(HttpMethod.POST, "/api/medications/*/activation",
                                "/api/medications/variants/*/activation").hasAuthority("orders.catalog.approve")
                        .requestMatchers(HttpMethod.POST, "/api/prescriptions", "/api/prescriptions/*/issue",
                                "/api/prescriptions/*/discontinue", "/api/medication-orders",
                                "/api/medication-orders/*/discontinue", "/api/medication-orders/*/substitutions")
                                .access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasRole("PHYSICIAN"),
                                AuthorityAuthorizationManager.hasAuthority("orders.issue")))
                        .requestMatchers(HttpMethod.POST, "/api/prescriptions/*/acknowledgments").access(
                                AuthorizationManagers.allOf(AuthorityAuthorizationManager.hasRole("NURSE"),
                                        AuthorityAuthorizationManager.hasAuthority("orders.acknowledge")))
                        // Listed first, because "/api/patients/*" would otherwise match it.
                        .requestMatchers(HttpMethod.GET, "/api/patients/statuses").hasAuthority("patient.lifecycle.read")
                        .requestMatchers(HttpMethod.GET, "/api/patients", "/api/patients/*", "/internal/patients/*")
                        .hasAuthority("patient.read")
                        .requestMatchers(HttpMethod.POST, "/api/patients").hasAuthority("patient.create")
                        .requestMatchers(HttpMethod.GET, "/api/patients/*/status", "/api/patients/*/status-history")
                        .hasAuthority("patient.lifecycle.read")
                        .requestMatchers(HttpMethod.PATCH, "/api/patients/*/status").hasAuthority("patient.lifecycle.write")
                        .requestMatchers(HttpMethod.GET, "/api/patients/*/medical-conditions", "/api/patients/*/allergies",
                                "/api/patients/*/allergy-status", "/api/patients/*/surgery-history",
                                "/api/patients/*/emergency-contact").hasAuthority("patient.clinical.read")
                        .requestMatchers(HttpMethod.POST, "/api/patients/*/medical-conditions", "/api/patients/*/allergies",
                                "/api/patients/*/surgery-history", "/api/patients/*/emergency-contact")
                        .hasAuthority("patient.clinical.write")
                        .requestMatchers(HttpMethod.PATCH, "/api/patients/*/allergy-status", "/api/patients/*/medical-conditions/*")
                        .hasAuthority("patient.clinical.write")
                        .requestMatchers(HttpMethod.PUT, "/api/patients/*/emergency-contact").hasAuthority("patient.clinical.write")
                        .requestMatchers(HttpMethod.GET, "/api/dialysis-sessions", "/api/dialysis-sessions/*")
                        .hasAuthority("treatment.read")
                        .requestMatchers(HttpMethod.POST, "/api/dialysis-sessions").hasAuthority("treatment.write")
                        .requestMatchers(HttpMethod.GET, "/api/treatment-sheets", "/api/treatment-sheets/*",
                                "/api/treatment-sheets/*/attendance-delivery")
                        .hasAuthority("treatment.read")
                        .requestMatchers(HttpMethod.POST, "/api/treatment-sheets").hasAuthority("treatment.write")
                        .requestMatchers(HttpMethod.PUT, "/api/treatment-sheets/*").hasAuthority("treatment.write")
                        .requestMatchers(HttpMethod.GET, "/api/treatment-sheets/*/complications",
                                "/api/treatment-sheets/*/complications/*", "/api/treatment-sheets/*/interventions",
                                "/api/treatment-sheets/*/interventions/*").hasAuthority("treatment.session-events.read")
                        .requestMatchers(HttpMethod.POST, "/api/treatment-sheets/*/complications",
                                "/api/treatment-sheets/*/interventions").hasAuthority("treatment.session-events.record")
                        .requestMatchers(HttpMethod.GET, "/api/vascular-accesses", "/api/vascular-accesses/*")
                        .hasAuthority("treatment.access.read")
                        .requestMatchers(HttpMethod.POST, "/api/vascular-accesses").hasAuthority("treatment.access.approve")
                        .requestMatchers(HttpMethod.PUT, "/api/vascular-accesses/*/primary", "/api/vascular-accesses/*/end")
                        .hasAuthority("treatment.access.manage")
                        .requestMatchers(HttpMethod.POST, "/api/treatment-sheets/*/sign").access(
                                AuthorizationManagers.allOf(
                                        AuthorityAuthorizationManager.hasRole("NURSE"),
                                        AuthorityAuthorizationManager.hasAuthority("treatment.sign")))
                        .anyRequest().denyAll())
                .build();
    }
}
