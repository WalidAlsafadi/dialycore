package org.dialycore.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Locks a username for five minutes after five failed sign-ins within five minutes. Unknown names are counted
 * too, so the answer does not reveal which accounts exist. State is per instance and resets on restart.
 */
@Component
class LoginThrottle {
    static final int ATTEMPTS = 5;
    static final Duration WINDOW = Duration.ofMinutes(5);
    private static final int TRACKED = 10_000;

    private final Clock clock;
    private final Map<String, Failures> failures = new LinkedHashMap<>(16, 0.75f, true) {
        @java.lang.Override
        protected boolean removeEldestEntry(Map.Entry<String, Failures> eldest) {
            return size() > TRACKED;
        }
    };

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    synchronized boolean locked(String username) {
        var recorded = failures.get(username);
        if (recorded == null) return false;
        if (!clock.instant().isBefore(recorded.until())) {
            failures.remove(username);
            return false;
        }
        return recorded.count() >= ATTEMPTS;
    }

    synchronized void failed(String username) {
        var recorded = locked(username) ? null : failures.get(username);
        int count = recorded == null ? 1 : recorded.count() + 1;
        // The window starts at the first failure; reaching the limit restarts it as the lock.
        var until = recorded == null || count >= ATTEMPTS ? clock.instant().plus(WINDOW) : recorded.until();
        failures.put(username, new Failures(count, until));
    }

    synchronized void succeeded(String username) {
        failures.remove(username);
    }

    private record Failures(int count, Instant until) {}
}
