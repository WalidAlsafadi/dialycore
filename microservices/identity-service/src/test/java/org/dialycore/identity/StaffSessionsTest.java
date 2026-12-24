package org.dialycore.identity;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffSessionsTest {
    private static KeyPair keys;
    private final IdentityRepository store = mock(IdentityRepository.class);
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4);
    private final UUID staffId = UUID.randomUUID();

    @BeforeAll
    static void createKeys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
    }

    @Test
    void signsAccessAndOnlyPersistsTheRefreshDigest() {
        var service = sessions();
        String password = UUID.randomUUID().toString();
        when(store.accountByUsername("demo-nurse")).thenReturn(Optional.of(
                new IdentityRepository.Account(staffId, passwords.encode(password), "Demo Nurse", true)));
        when(store.roles(staffId)).thenReturn(List.of("NURSE"));
        when(store.permissions(staffId)).thenReturn(List.of("patient.read", "treatment.sign"));
        var tokens = service.login("Demo-Nurse", password, "Demo").orElseThrow();
        var decoder = new IdentitySecurity().identityJwtDecoder((RSAPublicKey) keys.getPublic());
        var jwt = decoder.decode(tokens.accessToken());

        assertThat(jwt.getSubject()).isEqualTo(staffId.toString());
        assertThat(jwt.getClaimAsString("sid")).isEqualTo(tokens.staff().sessionId().toString());
        assertThat(jwt.getClaimAsStringList("permissions")).containsExactly("patient.read", "treatment.sign");
        assertThat(tokens.expiresIn()).isEqualTo(300);
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(300));
        verify(store).createSession(eq(tokens.staff().sessionId()), eq(staffId), eq("Demo"),
                org.mockito.ArgumentMatchers.argThat(digest -> digest.matches("[0-9a-f]{64}")
                        && !digest.equals(tokens.refreshToken())), any(), any());
        assertThatThrownBy(() -> decoder.decode("invalid")).isInstanceOf(JwtException.class);
    }

    @Test
    void deniesAnInactiveAccountAndRecordsTheOutcomeWithoutCredentials() {
        var service = sessions();
        String password = UUID.randomUUID().toString();
        when(store.accountByUsername("demo-nurse")).thenReturn(Optional.of(
                new IdentityRepository.Account(staffId, passwords.encode(password), "Demo Nurse", false)));

        assertThat(service.login("demo-nurse", password, "Demo")).isEmpty();
        verify(store, never()).createSession(any(), any(), any(), any(), any(), any());
        verify(store).audit(eq("LOGIN"), eq("DENIED"), eq(null), eq(null), eq(null), any(OffsetDateTime.class));
    }

    private StaffSessions sessions() {
        var jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic()).privateKey(keys.getPrivate()).build();
        return new StaffSessions(store, passwords, new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk))),
                Clock.systemUTC(), new LoginThrottle(Clock.systemUTC()));
    }
}
