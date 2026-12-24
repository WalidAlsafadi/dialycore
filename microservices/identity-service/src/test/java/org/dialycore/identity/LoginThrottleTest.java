package org.dialycore.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LoginThrottleTest {
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final LoginThrottle throttle = new LoginThrottle(new Clock() {
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    });

    private void fail(int times) {
        for (int i = 0; i < times; i++) throttle.failed("demo-nurse");
    }

    @Test
    void locksOnlyTheFailingNameAtTheLimit() {
        fail(LoginThrottle.ATTEMPTS - 1);
        assertThat(throttle.locked("demo-nurse")).isFalse();
        fail(1);
        assertThat(throttle.locked("demo-nurse")).isTrue();
        assertThat(throttle.locked("demo-physician")).isFalse();
    }

    @Test
    void unlocksAfterTheWindow() {
        fail(LoginThrottle.ATTEMPTS);
        now = now.plus(LoginThrottle.WINDOW).minus(Duration.ofSeconds(1));
        assertThat(throttle.locked("demo-nurse")).isTrue();
        now = now.plusSeconds(1);
        assertThat(throttle.locked("demo-nurse")).isFalse();
    }

    @Test
    void forgetsOldFailuresAndClearsOnSuccess() {
        fail(LoginThrottle.ATTEMPTS - 1);
        now = now.plus(LoginThrottle.WINDOW);
        fail(1);
        assertThat(throttle.locked("demo-nurse")).isFalse();
        fail(LoginThrottle.ATTEMPTS - 2);
        throttle.succeeded("demo-nurse");
        fail(LoginThrottle.ATTEMPTS - 1);
        assertThat(throttle.locked("demo-nurse")).isFalse();
    }
}
