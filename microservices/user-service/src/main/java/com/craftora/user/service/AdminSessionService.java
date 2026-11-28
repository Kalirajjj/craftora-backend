package com.craftora.user.service;

import com.craftora.user.model.AdminSession;
import com.craftora.user.model.AdminUser;
import com.craftora.user.repository.AdminSessionRepository;
import com.craftora.user.repository.AdminUserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Admin sign-in: the password is checked once and exchanged for a random session token.
 * Tokens start with "adm_" so they can't be confused with customer tokens, last 8 hours,
 * and are revoked on sign-out (or when the admin is disabled / changes password).
 */
@Service
public class AdminSessionService {
    public static final String TOKEN_PREFIX = "adm_";
    public static final Duration SESSION_LENGTH = Duration.ofHours(8);

    private final AdminSessionRepository sessions;
    private final AdminUserRepository admins;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle throttle;
    private final SecureRandom random = new SecureRandom();

    public AdminSessionService(AdminSessionRepository sessions, AdminUserRepository admins,
                               PasswordEncoder passwordEncoder, LoginThrottle throttle) {
        this.sessions = sessions;
        this.admins = admins;
        this.passwordEncoder = passwordEncoder;
        this.throttle = throttle;
    }

    public enum LoginStatus { OK, INVALID, LOCKED }

    public record LoginResult(LoginStatus status, String token, AdminUser admin, LocalDateTime expiresAt) {}

    public LoginResult login(String username, String password) {
        String user = username == null ? "" : username.trim();
        if (user.isEmpty() || password == null || password.isEmpty()) {
            return new LoginResult(LoginStatus.INVALID, null, null, null);
        }
        if (throttle.isLocked("admin", user)) {
            return new LoginResult(LoginStatus.LOCKED, null, null, null);
        }
        Optional<AdminUser> found = admins.findByUsername(user);
        if (found.isEmpty() || !found.get().isEnabled() || !passwordEncoder.matches(password, found.get().getPasswordHash())) {
            throttle.recordFailure("admin", user);
            return new LoginResult(LoginStatus.INVALID, null, null, null);
        }
        throttle.recordSuccess("admin", user);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime expiresAt = LocalDateTime.now().plus(SESSION_LENGTH);
        sessions.save(new AdminSession(found.get(), hash(token), expiresAt));
        return new LoginResult(LoginStatus.OK, token, found.get(), expiresAt);
    }

    /** The enabled admin for a valid, unexpired token. */
    public Optional<AdminUser> resolve(String token) {
        if (token == null || !token.startsWith(TOKEN_PREFIX)) return Optional.empty();
        return sessions.findByTokenHashAndExpiresAtAfter(hash(token), LocalDateTime.now())
                .map(AdminSession::getAdmin)
                .filter(AdminUser::isEnabled);
    }

    public void logout(String token) {
        if (token != null && token.startsWith(TOKEN_PREFIX)) sessions.deleteByTokenHash(hash(token));
    }

    /** Signs an admin out everywhere (call after a password change or when disabling the account). */
    public void revokeAll(Long adminId) {
        sessions.deleteByAdminId(adminId);
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void deleteExpired() {
        sessions.deleteExpired(LocalDateTime.now());
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /** "Bearer adm_..." -> "adm_...", otherwise null. */
    public static String bearerToken(String header) {
        if (header == null || !header.startsWith("Bearer ")) return null;
        String token = header.substring(7).trim();
        return token.startsWith(TOKEN_PREFIX) ? token : null;
    }
}
