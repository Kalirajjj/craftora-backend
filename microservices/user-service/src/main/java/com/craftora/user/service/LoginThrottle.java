package com.craftora.user.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Slows down password guessing. After {@value #MAX_FAILURES} wrong passwords for the same account
 * within {@link #WINDOW}, further attempts for that account are refused until the window passes.
 * In-memory, which is fine for a single user-service instance.
 */
@Component
public class LoginThrottle {
    static final int MAX_FAILURES = 8;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private record Attempts(int failures, Instant windowStart) {}

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    private static String key(String kind, String account) {
        return kind + ":" + (account == null ? "" : account.trim().toLowerCase(Locale.ROOT));
    }

    public boolean isLocked(String kind, String account) {
        Attempts a = attempts.get(key(kind, account));
        if (a == null) return false;
        if (a.windowStart().plus(WINDOW).isBefore(Instant.now())) {
            attempts.remove(key(kind, account));
            return false;
        }
        return a.failures() >= MAX_FAILURES;
    }

    public void recordFailure(String kind, String account) {
        Instant now = Instant.now();
        attempts.compute(key(kind, account), (k, a) -> {
            if (a == null || a.windowStart().plus(WINDOW).isBefore(now)) return new Attempts(1, now);
            return new Attempts(a.failures() + 1, a.windowStart());
        });
    }

    public void recordSuccess(String kind, String account) {
        attempts.remove(key(kind, account));
    }

    @Scheduled(fixedDelay = 300_000)
    public void sweep() {
        Instant cutoff = Instant.now().minus(WINDOW);
        attempts.entrySet().removeIf(e -> e.getValue().windowStart().isBefore(cutoff));
    }
}
