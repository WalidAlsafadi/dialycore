package org.dialycore.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.dialycore.security.TreatmentWorkload.*;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class WorkloadJwtTest {
    private static final Instant NOW = Instant.parse("2026-12-22T11:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String THUMBPRINT = "A".repeat(43);
    private static KeyPair key;
    private static JwtEncoder issuer;

    @BeforeAll
    static void keys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key = generator.generateKeyPair();
        issuer = signer(key);
    }

    @Test
    void acceptsExactlyTheCertificateBoundLookupIdentity() {
        var jwt = decoder((RSAPublicKey) key.getPublic(), CLOCK).decode(token(claims -> {}));
        assertThat(jwt.getSubject()).isEqualTo(SUBJECT);
        assertThat(confirmationThumbprint(jwt)).contains(THUMBPRINT);
        assertThat(jwt.getClaims()).doesNotContainKeys("sid", "roles", "permissions");
    }

    @Test
    void rejectsWrongOrAdditionalAudienceAndScope() {
        rejects(claims -> claims.audience(List.of("dialycore-staff-api")));
        rejects(claims -> claims.audience(List.of(AUDIENCE, "dialycore-staff-api")));
        rejects(claims -> claims.claim("scope", SCOPE + " scheduling.book"));
        rejects(claims -> claims.claim("scope", ATTENDANCE_SCOPE));
    }

    @Test
    void attendanceDecoderAcceptsOnlyItsDistinctScope() {
        var attendance = decoder((RSAPublicKey) key.getPublic(), CLOCK, ATTENDANCE_SCOPE);
        var signed = token(claims -> claims.claim("scope", ATTENDANCE_SCOPE));
        assertThat(attendance.decode(signed).getClaimAsString("scope")).isEqualTo(ATTENDANCE_SCOPE);
        assertThatThrownBy(() -> attendance.decode(token(claims -> {}))).isInstanceOf(JwtException.class);
    }

    @Test
    void auditScopeRequiresOnlyTheAuditAudienceAndCannotAccessScheduling() {
        var audit = decoder((RSAPublicKey) key.getPublic(), CLOCK, AUDIT_SCOPE);
        var signed = token(claims -> claims.audience(List.of(AUDIT_AUDIENCE)).claim("scope", AUDIT_SCOPE));
        assertThat(audit.decode(signed).getAudience()).containsExactly(AUDIT_AUDIENCE);
        assertThatThrownBy(() -> audit.decode(token(claims -> claims.claim("scope", AUDIT_SCOPE))))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> audit.decode(token(claims -> {}))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder((RSAPublicKey) key.getPublic(), CLOCK, SCOPE, ATTENDANCE_SCOPE).decode(signed))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsStaffAndAnotherWorkloadEvenWhenIssuerSignatureIsValid() {
        rejects(claims -> claims.subject("orders-service"));
        rejects(claims -> claims.claim("token_type", "staff"));
        rejects(claims -> claims.claim("sid", "staff-session"));
        rejects(claims -> claims.claim("roles", List.of("NURSE")));
    }

    @Test
    void rejectsExpiredPrematureOverlongAndUnboundTokens() {
        rejects(claims -> claims.issuedAt(NOW.minusSeconds(60)).expiresAt(NOW));
        rejects(claims -> claims.notBefore(NOW.plusSeconds(1)));
        rejects(claims -> claims.expiresAt(NOW.plusSeconds(61)));
        rejects(claims -> claims.claim("cnf", confirmation("invalid")));
    }

    @Test
    void rejectsAValidLookingTokenSignedByADifferentKey() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var untrusted = signer(generator.generateKeyPair()).encode(parameters(claims -> {})).getTokenValue();
        assertThatThrownBy(() -> decoder((RSAPublicKey) key.getPublic(), CLOCK).decode(untrusted))
                .isInstanceOf(JwtException.class);
    }

    private static void rejects(Consumer<JwtClaimsSet.Builder> change) {
        assertThatThrownBy(() -> decoder((RSAPublicKey) key.getPublic(), CLOCK).decode(token(change)))
                .isInstanceOf(JwtException.class);
    }

    private static String token(Consumer<JwtClaimsSet.Builder> change) {
        return issuer.encode(parameters(change)).getTokenValue();
    }

    private static JwtEncoderParameters parameters(Consumer<JwtClaimsSet.Builder> change) {
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(SUBJECT).audience(List.of(AUDIENCE))
                .issuedAt(NOW).expiresAt(NOW.plus(LIFETIME)).claim("token_type", TOKEN_TYPE)
                .claim("scope", SCOPE).claim("cnf", confirmation(THUMBPRINT));
        change.accept(claims);
        return JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build());
    }

    private static JwtEncoder signer(KeyPair pair) {
        var jwk = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate()).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
    }
}
