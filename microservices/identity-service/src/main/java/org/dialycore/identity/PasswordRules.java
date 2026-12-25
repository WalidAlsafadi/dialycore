package org.dialycore.identity;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Password requirements and generated temporary credentials. BCrypt reads at most 72 bytes. */
final class PasswordRules {
    static final int MINIMUM = 12;
    // No 0/O or 1/l/I, because an administrator reads a temporary credential out to its owner.
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordRules() {}

    static void check(String username, String password) {
        if (password.length() < MINIMUM || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw invalid("A password needs " + MINIMUM + " to 72 characters");
        }
        if (password.isBlank() || password.toLowerCase(Locale.ROOT).contains(username)) {
            throw invalid("A password cannot contain the username");
        }
    }

    static String temporary() {
        var result = new StringBuilder(20);
        for (int index = 0; index < 20; index++) result.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return result.toString();
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }
}
