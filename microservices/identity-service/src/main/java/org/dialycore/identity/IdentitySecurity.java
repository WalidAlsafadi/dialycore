package org.dialycore.identity;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

import java.io.IOException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.WorkloadTlsServer;

@Configuration(proxyBeanMethods = false)
@Import(WorkloadTlsServer.class)
class IdentitySecurity {
    static final String ISSUER = "dialycore-identity";
    static final String AUDIENCE = "dialycore-staff-api";

    @Bean
    Clock identityClock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    RSAPublicKey identityPublicKey(@Value("${dialycore.identity.public-key}") Resource source) throws IOException {
        try (var input = source.getInputStream()) {
            return RsaKeyConverters.x509().convert(input);
        }
    }

    @Bean
    JwtEncoder identityJwtEncoder(RSAPublicKey publicKey,
                                  @Value("${dialycore.identity.private-key}") Resource source) throws IOException {
        RSAPrivateKey privateKey;
        try (var input = source.getInputStream()) {
            privateKey = RsaKeyConverters.pkcs8().convert(input);
        }
        if (publicKey.getModulus().bitLength() < 2048 || !publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalArgumentException("Identity requires matching RSA keys of at least 2048 bits");
        }
        var key = new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }

    @Bean
    JwtDecoder identityJwtDecoder(RSAPublicKey publicKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER), new JwtAudienceValidator(AUDIENCE)));
        return decoder;
    }

    @Bean
    @Order(1)
    SecurityFilterChain workloadFilterChain(HttpSecurity http, RSAPublicKey publicKey, Clock clock,
            @Value("${dialycore.workload.tls.port:0}") int port) throws Exception {
        return http.securityMatcher(TreatmentWorkload.TOKEN_PATH, TreatmentWorkload.CURRENT_PATH,
                        TreatmentWorkload.ATTENDANCE_TOKEN_PATH, TreatmentWorkload.AUDIT_TOKEN_PATH)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access
                        .requestMatchers(HttpMethod.POST, TreatmentWorkload.TOKEN_PATH,
                                TreatmentWorkload.ATTENDANCE_TOKEN_PATH, TreatmentWorkload.AUDIT_TOKEN_PATH)
                        .access((auth, context) -> new AuthorizationDecision(
                                TreatmentWorkload.securePort(context.getRequest(), port)))
                        .requestMatchers(HttpMethod.GET, TreatmentWorkload.CURRENT_PATH)
                        .access((auth, context) -> new AuthorizationDecision(
                                TreatmentWorkload.securePort(context.getRequest(), port)
                                        && auth.get() instanceof JwtAuthenticationToken))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(TreatmentWorkload.decoder(publicKey, clock,
                        TreatmentWorkload.SCOPE, TreatmentWorkload.ATTENDANCE_SCOPE, TreatmentWorkload.AUDIT_SCOPE))))
                .build();
    }

    @Bean
    SecurityFilterChain identityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access
                        .requestMatchers(HttpMethod.POST, "/api/identity/login", "/api/identity/refresh").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/identity/me", "/api/identity/sessions", "/api/identity/sessions/*/revoke").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/identity/password").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/identity/staff-names").authenticated()
                        // Signed in here; StaffDirectory then requires the live identity.staff.manage permission.
                        .requestMatchers(HttpMethod.GET, "/api/identity/staff", "/api/identity/permissions",
                                "/api/identity/staff-changes", "/api/identity/roles",
                                "/api/identity/staff/*/security-events").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/identity/staff",
                                "/api/identity/staff/*/password-reset").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/identity/staff/*/permissions/*",
                                "/api/identity/staff/*/active", "/api/identity/staff/*/roles").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                .build();
    }
}
