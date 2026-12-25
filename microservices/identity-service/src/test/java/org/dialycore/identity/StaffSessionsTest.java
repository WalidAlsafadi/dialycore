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
        verify(store).audit(eq("LOGIN"), eq("DENIED"), eq(null), eq(null), eq(staffId), any(OffsetDateTime.class));
    }

    @Test
    void aTemporaryCredentialCarriesNoPermissionUntilItIsReplaced() {
        var service = sessions();
        String password = UUID.randomUUID().toString();
        when(store.accountByUsername("new.nurse")).thenReturn(Optional.of(
                new IdentityRepository.Account(staffId, passwords.encode(password), "Synthetic Nurse", true)));
        when(store.permissions(staffId)).thenReturn(List.of("patient.read"));
        when(store.passwordChangeRequired(staffId)).thenReturn(true);

        var tokens = service.login("new.nurse", password, "Demo").orElseThrow();

        assertThat(tokens.staff().passwordChangeRequired()).isTrue();
        assertThat(tokens.staff().permissions()).isEmpty();
    }

    @Test
    void changingAPasswordNeedsTheCurrentOneAndRevokesEveryOtherSession() {
        var service = sessions();
        String password = UUID.randomUUID().toString();
        var account = new IdentityRepository.Account(staffId, passwords.encode(password), "Synthetic Nurse", true);
        when(store.accountByUsername("new.nurse")).thenReturn(Optional.of(account));
        when(store.username(staffId)).thenReturn("new.nurse");
        when(store.liveDisplayName(eq(staffId), any(), any())).thenReturn(Optional.of("Synthetic Nurse"));
        var access = mock(org.springframework.security.oauth2.jwt.Jwt.class);
        when(access.getSubject()).thenReturn(staffId.toString());
        when(access.getClaimAsString("sid")).thenReturn(UUID.randomUUID().toString());
        String replacement = "Replacement-" + UUID.randomUUID();

        assertThatThrownBy(() -> service.changePassword(access, "not-the-password", replacement, "Demo"))
                .hasMessageContaining("current password");
        assertThatThrownBy(() -> service.changePassword(access, password, "short", "Demo"))
                .hasMessageContaining("12 to 72");
        assertThatThrownBy(() -> service.changePassword(access, password, "x-new.nurse-long-enough", "Demo"))
                .hasMessageContaining("username");
        assertThatThrownBy(() -> service.changePassword(access, password, password, "Demo"))
                .hasMessageContaining("not using now");
        verify(store, never()).setPassword(any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any());

        service.changePassword(access, password, replacement, "Demo");

        verify(store).setPassword(eq(staffId), org.mockito.ArgumentMatchers.argThat(
                hash -> passwords.matches(replacement, hash)), eq(false), any());
        verify(store).revokeAll(eq(staffId), any());
        verify(store).createSession(any(), eq(staffId), eq("Demo"), any(), any(), any());
    }

    @Test
    void temporaryCredentialsAreLongAndDifferent() {
        assertThat(PasswordRules.temporary()).hasSize(20).isNotEqualTo(PasswordRules.temporary());
    }

    private StaffSessions sessions() {
        var jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic()).privateKey(keys.getPrivate()).build();
        return new StaffSessions(store, passwords, new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk))),
                Clock.systemUTC(), new LoginThrottle(Clock.systemUTC()));
    }
}
