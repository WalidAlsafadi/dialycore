package org.dialycore.identity;

import static org.dialycore.security.TreatmentWorkload.*;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class WorkloadTokens {
    private final JdbcClient db;
    private final JwtEncoder encoder;
    private final Clock clock;

    WorkloadTokens(JdbcClient db, JwtEncoder encoder, Clock clock) {
        this.db = db;
        this.encoder = encoder;
        this.clock = clock;
    }

    Token issue(String thumbprint) {
        requireCurrentCredential(thumbprint);
        var now = clock.instant();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(SUBJECT).audience(List.of(AUDIENCE))
                .id(UUID.randomUUID().toString()).issuedAt(now).expiresAt(now.plus(LIFETIME))
                .claim("token_type", TOKEN_TYPE).claim("scope", SCOPE).claim("cnf", confirmation(thumbprint)).build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return new Token(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), LIFETIME.toSeconds());
    }

    void checkCurrent(Jwt token) {
        requireCurrentCredential(confirmationThumbprint(token).orElseThrow(WorkloadTokens::unauthorized));
    }

    private void requireCurrentCredential(String thumbprint) {
        boolean active = db.sql("""
                SELECT EXISTS (SELECT 1 FROM workload_credential
                    WHERE certificate_thumbprint = :thumbprint AND workload_id = :workload AND revoked_at IS NULL)
                """).param("thumbprint", thumbprint).param("workload", SUBJECT).query(Boolean.class).single();
        if (!active) throw unauthorized();
    }

    static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Workload credential is unavailable");
    }

    record Token(String accessToken, long expiresIn) {}
}
