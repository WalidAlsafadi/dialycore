package org.dialycore.security;

import jakarta.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

public final class TreatmentWorkload {
    public static final String ISSUER = "dialycore-identity";
    public static final String SUBJECT = "treatment-service";
    public static final String AUDIENCE = "dialycore-scheduling-internal";
    public static final String TOKEN_TYPE = "workload";
    public static final String SCOPE = "scheduling.lookup";
    public static final String ATTENDANCE_SCOPE = "scheduling.attendance.confirm";
    public static final String AUDIT_SCOPE = "audit.events.ingest";
    public static final String AUDIT_AUDIENCE = "dialycore-audit-internal";
    public static final Duration LIFETIME = Duration.ofSeconds(60);
    public static final String TOKEN_PATH = "/internal/workload-token";
    public static final String CURRENT_PATH = TOKEN_PATH + "/current";
    public static final String ATTENDANCE_TOKEN_PATH = TOKEN_PATH + "/attendance";
    public static final String AUDIT_TOKEN_PATH = TOKEN_PATH + "/audit";
    private static final String CERTIFICATES = "jakarta.servlet.request.X509Certificate";

    private TreatmentWorkload() {}

    public static JwtDecoder decoder(RSAPublicKey signingKey, Clock clock) {
        return decoder(signingKey, clock, SCOPE);
    }

    public static JwtDecoder decoder(RSAPublicKey signingKey, Clock clock, String... acceptedScopes) {
        var decoder = NimbusJwtDecoder.withPublicKey(signingKey).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtIssuerValidator(ISSUER), jwt -> validate(jwt, clock, List.of(acceptedScopes))));
        return decoder;
    }

    public static Map<String, String> confirmation(String thumbprint) {
        return Map.of("x5t#S256", thumbprint);
    }

    public static Optional<String> presentedCertificate(HttpServletRequest request) {
        if (!(request.getAttribute(CERTIFICATES) instanceof X509Certificate[] certificates) || certificates.length == 0) {
            return Optional.empty();
        }
        return certificateThumbprint(certificates[0]);
    }

    public static Optional<String> certificateThumbprint(X509Certificate certificate) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            return Optional.of(Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        } catch (CertificateEncodingException exception) {
            return Optional.empty();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public static Optional<String> confirmationThumbprint(Jwt jwt) {
        Object claim = jwt.getClaims().get("cnf");
        if (claim instanceof Map<?, ?> confirmation && confirmation.size() == 1
                && confirmation.get("x5t#S256") instanceof String thumbprint
                && thumbprint.matches("[A-Za-z0-9_-]{43}")) {
            return Optional.of(thumbprint);
        }
        return Optional.empty();
    }

    private static OAuth2TokenValidatorResult validate(Jwt jwt, Clock clock, List<String> acceptedScopes) {
        var now = clock.instant();
        var issuedAt = jwt.getIssuedAt();
        var expiry = jwt.getExpiresAt();
        var notBefore = jwt.getNotBefore();
        if (!SUBJECT.equals(jwt.getSubject())
                || !TOKEN_TYPE.equals(jwt.getClaims().get("token_type"))
                || !(jwt.getClaims().get("scope") instanceof String scope) || !acceptedScopes.contains(scope)
                || !List.of(audience(scope)).equals(jwt.getAudience())
                || jwt.hasClaim("sid") || jwt.hasClaim("roles") || jwt.hasClaim("permissions")
                || issuedAt == null || expiry == null || issuedAt.isAfter(now) || !expiry.isAfter(now)
                || !expiry.isAfter(issuedAt) || expiry.isAfter(issuedAt.plus(LIFETIME))
                || (notBefore != null && notBefore.isAfter(now)) || confirmationThumbprint(jwt).isEmpty()) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        }
        return OAuth2TokenValidatorResult.success();
    }

    public static String audience(String scope) {
        return AUDIT_SCOPE.equals(scope) ? AUDIT_AUDIENCE : AUDIENCE;
    }

    public static boolean securePort(HttpServletRequest request, int port) {
        return port > 0 && request.isSecure() && request.getLocalPort() == port;
    }
}
