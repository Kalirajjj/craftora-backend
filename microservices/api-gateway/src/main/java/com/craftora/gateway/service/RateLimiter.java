package com.craftora.gateway.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Per-visitor limits on public actions that bots like to abuse (sign-ups, password emails, the
 * contact form, review votes, coupon guessing). Counts are kept in memory, which is fine for a
 * single gateway instance.
 */
@Component
public class RateLimiter {

    /** One limit: at most {@code max} matching requests per {@code window}. */
    record Rule(String name, String method, Pattern path, int max, Duration window, boolean perPath) {}

    static final List<Rule> RULES = List.of(
            new Rule("contact", "POST", Pattern.compile("^/api/contact/?$"), 5, Duration.ofMinutes(10), false),
            new Rule("register", "POST", Pattern.compile("^/api/customer/auth/register/?$"), 5, Duration.ofHours(1), false),
            new Rule("auth-email", "POST", Pattern.compile("^/api/customer/auth/(forgot-password|resend-verification)/?$"), 5, Duration.ofHours(1), false),
            new Rule("login", "POST", Pattern.compile("^/api/customer/auth/login/?$"), 20, Duration.ofMinutes(10), false),
            new Rule("admin-login", "POST", Pattern.compile("^/api/admin/session/?$"), 10, Duration.ofMinutes(10), false),
            // One "helpful" vote per review per visitor per day, and no more than 60 votes an hour overall
            new Rule("helpful-once", "POST", Pattern.compile("^/api/reviews/[^/]+/helpful/?$"), 1, Duration.ofDays(1), true),
            new Rule("helpful", "POST", Pattern.compile("^/api/reviews/[^/]+/helpful/?$"), 60, Duration.ofHours(1), false),
            new Rule("coupon", "POST", Pattern.compile("^/api/offers/validate/?$"), 30, Duration.ofMinutes(10), false),
            new Rule("quote", "POST", Pattern.compile("^/api/custom-requests/?$"), 10, Duration.ofHours(1), false),
            new Rule("review", "POST", Pattern.compile("^/api/products/[^/]+/reviews/?$"), 10, Duration.ofHours(1), false),
            new Rule("review-photo", "POST", Pattern.compile("^/api/customer/reviews/upload/?$"), 30, Duration.ofHours(1), false)
    );

    private record Window(Instant start, Duration length, int count) {}

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /** Result of a check: allowed, or refused with the seconds until the visitor may try again. */
    public record Decision(boolean allowed, long retryAfterSeconds) {}

    public Decision check(String method, String path, String clientIp) {
        Instant now = Instant.now();
        for (Rule rule : RULES) {
            if (!rule.method().equalsIgnoreCase(method) || !rule.path().matcher(path).matches()) continue;
            String key = rule.name() + "|" + clientIp + (rule.perPath() ? "|" + path : "");
            Window w = windows.compute(key, (k, old) -> {
                if (old == null || old.start().plus(old.length()).isBefore(now)) return new Window(now, rule.window(), 1);
                return new Window(old.start(), old.length(), old.count() + 1);
            });
            if (w.count() > rule.max()) {
                long retry = Math.max(1, Duration.between(now, w.start().plus(w.length())).toSeconds());
                return new Decision(false, retry);
            }
        }
        return new Decision(true, 0);
    }

    /**
     * The visitor's IP. Behind Render's proxy the real address is the last entry of
     * X-Forwarded-For (entries before it can be typed in by the client, so they are ignored).
     */
    public static String clientIp(String forwardedFor, String remoteAddr) {
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String[] parts = forwardedFor.split(",");
            String last = parts[parts.length - 1].trim();
            if (!last.isEmpty()) return last;
        }
        return remoteAddr == null ? "unknown" : remoteAddr;
    }

    @Scheduled(fixedDelay = 300_000)
    public void sweep() {
        Instant now = Instant.now();
        windows.entrySet().removeIf(e -> e.getValue().start().plus(e.getValue().length()).isBefore(now));
    }
}
