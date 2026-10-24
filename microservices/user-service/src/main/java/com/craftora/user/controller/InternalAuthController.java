package com.craftora.user.controller;

import com.craftora.user.model.AdminUser;
import com.craftora.user.model.CustomerAccount;
import com.craftora.user.repository.AdminUserRepository;
import com.craftora.user.repository.CustomerSessionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

@RestController
@RequestMapping("/api/internal/auth")
public class InternalAuthController {

    private final CustomerSessionRepository sessions;
    private final AdminUserRepository adminUsers;
    private final PasswordEncoder passwordEncoder;

    public InternalAuthController(CustomerSessionRepository sessions,
                                  AdminUserRepository adminUsers,
                                  PasswordEncoder passwordEncoder) {
        this.sessions = sessions;
        this.adminUsers = adminUsers;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping("/validate")
    public ResponseEntity<AuthValidationResponse> validate(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {

        if (authHeader == null || authHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new AuthValidationResponse(false, null, null, "ANONYMOUS"));
        }

        if (authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            if (!token.isEmpty()) {
                try {
                    String tokenHash = HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
                    var optSession = sessions.findByTokenHashAndExpiresAtAfter(tokenHash, LocalDateTime.now());
                    if (optSession.isPresent()) {
                        CustomerAccount customer = optSession.get().getCustomer();
                        return ResponseEntity.ok(new AuthValidationResponse(
                                true, customer.getId(), customer.getEmail(), "ROLE_CUSTOMER"));
                    }
                } catch (Exception ignored) {
                }
            }
        } else if (authHeader.startsWith("Basic ")) {
            String encoded = authHeader.substring(6).trim();
            try {
                String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
                int colonIndex = decoded.indexOf(':');
                if (colonIndex > 0) {
                    String username = decoded.substring(0, colonIndex);
                    String password = decoded.substring(colonIndex + 1);

                    Optional<AdminUser> optAdmin = adminUsers.findByUsername(username);
                    if (optAdmin.isPresent()) {
                        AdminUser admin = optAdmin.get();
                        if (admin.isEnabled() && passwordEncoder.matches(password, admin.getPasswordHash())) {
                            return ResponseEntity.ok(new AuthValidationResponse(
                                    true, admin.getId(), admin.getUsername(), "ROLE_ADMIN"));
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new AuthValidationResponse(false, null, null, "ANONYMOUS"));
    }

    public record AuthValidationResponse(boolean authenticated, Long userId, String email, String role) {}
}
