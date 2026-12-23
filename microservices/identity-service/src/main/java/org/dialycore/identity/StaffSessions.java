package org.dialycore.identity;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.codec.Hex;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
class StaffSessions {
    private static final int ACCESS_SECONDS = 300;
    private final IdentityRepository repository;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final Clock clock;
    private final LoginThrottle throttle;
    private final SecureRandom random = new SecureRandom();
    private final String dummyPassword;

    StaffSessions(IdentityRepository repository, PasswordEncoder passwords, JwtEncoder encoder, Clock clock,
                  LoginThrottle throttle) {
        this.throttle = throttle;
        this.repository = repository;
        this.passwords = passwords;
        this.encoder = encoder;
        this.clock = clock;
        this.dummyPassword = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    Optional<Tokens> login(String username, String password, String device) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        String name = username.strip().toLowerCase(Locale.ROOT);
        if (throttle.locked(name)) {
            repository.audit("LOGIN", "THROTTLED", null, null, null, now);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many failed sign-ins. Try again later.");
        }
        var account = repository.accountByUsername(name).orElse(null);
        String encoded = account == null ? dummyPassword : account.passwordHash();
        boolean valid = password.getBytes(StandardCharsets.UTF_8).length <= 72 && passwords.matches(password, encoded);
        if (account == null || !account.active() || !valid) {
            throttle.failed(name);
            repository.audit("LOGIN", "DENIED", null, null, null, now);
            return Optional.empty();
        }
        throttle.succeeded(name);
        UUID session = UUID.randomUUID();
        String refresh = generateRefresh();
        repository.createSession(session, account.staffId(), device, digest(refresh), now, now.plusHours(8));
        repository.audit("LOGIN", "SUCCESS", account.staffId(), account.displayName(), session, now);
        return Optional.of(tokens(profile(account.staffId(), session, account.displayName()), refresh, now));
    }

    @Transactional
    Optional<Tokens> refresh(String current) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        String next = generateRefresh();
        var rotated = repository.rotate(digest(current), digest(next), now);
        if (rotated.isEmpty()) {
            repository.audit("REFRESH", "DENIED", null, null, null, now);
            return Optional.empty();
        }
        var session = rotated.get();
        repository.audit("REFRESH", "SUCCESS", session.staffId(), session.displayName(), session.sessionId(), now);
        return Optional.of(tokens(profile(session.staffId(), session.sessionId(), session.displayName()), next, now));
    }

    @Transactional(readOnly = true)
    Profile current(Jwt access) {
        return current(access, OffsetDateTime.now(clock));
    }

    @Transactional(readOnly = true)
    List<IdentityRepository.Device> devices(Jwt access) {
        return repository.devices(current(access).staffId());
    }

    @Transactional
    void revoke(Jwt access, UUID target) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Profile actor = current(access, now);
        if (!repository.revoke(actor.staffId(), target, now)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device session not found");
        }
        repository.audit("SESSION_REVOKED", "SUCCESS", actor.staffId(), actor.displayName(), target, now);
    }

    private Profile current(Jwt access, OffsetDateTime now) {
        UUID staff = uuidClaim(access.getSubject());
        UUID session = uuidClaim(access.getClaimAsString("sid"));
        String name = repository.liveDisplayName(staff, session, now).orElseThrow(StaffSessions::unauthorized);
        return profile(staff, session, name);
    }

    private Profile profile(UUID staff, UUID session, String name) {
        return new Profile(staff, session, name, repository.roles(staff), repository.permissions(staff));
    }

    private Tokens tokens(Profile profile, String refresh, OffsetDateTime now) {
        var claims = JwtClaimsSet.builder().issuer(IdentitySecurity.ISSUER).audience(List.of(IdentitySecurity.AUDIENCE))
                .subject(profile.staffId().toString()).claim("sid", profile.sessionId().toString())
                .claim("permissions", profile.permissions()).issuedAt(now.toInstant())
                .expiresAt(now.plusSeconds(ACCESS_SECONDS).toInstant()).build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return new Tokens(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(),
                refresh, ACCESS_SECONDS, profile);
    }

    private String generateRefresh() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String digest(String token) {
        try {
            return new String(Hex.encode(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII))));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static UUID uuidClaim(String claim) {
        if (claim != null) {
            try {
                return UUID.fromString(claim);
            } catch (IllegalArgumentException ignored) {
                // Reject malformed claims before issuing a database query.
            }
        }
        throw unauthorized();
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Staff session is unavailable");
    }

    record Profile(UUID staffId, UUID sessionId, String displayName, List<String> roles, List<String> permissions) {}
    record Tokens(String accessToken, String refreshToken, int expiresIn, Profile staff) {}
}
