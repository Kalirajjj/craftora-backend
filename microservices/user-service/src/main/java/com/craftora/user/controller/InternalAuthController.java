package com.craftora.user.controller;

import com.craftora.user.model.AdminUser;
import com.craftora.user.model.CustomerAccount;
import com.craftora.user.repository.CustomerSessionRepository;
import com.craftora.user.service.AdminSessionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;

@RestController
@RequestMapping("/api/internal/auth")
public class InternalAuthController {

    private final CustomerSessionRepository sessions;
    private final AdminSessionService adminSessions;

    public InternalAuthController(CustomerSessionRepository sessions, AdminSessionService adminSessions) {
        this.sessions = sessions;
        this.adminSessions = adminSessions;
    }

    @GetMapping("/validate")
    public ResponseEntity<AuthValidationResponse> validate(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {

        if (authHeader == null || authHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new AuthValidationResponse(false, null, null, "ANONYMOUS", null));
        }

        // Admin session token ("Bearer adm_..."). Admins no longer send their password (HTTP Basic).
        String adminToken = AdminSessionService.bearerToken(authHeader);
        if (adminToken != null) {
            Optional<AdminUser> admin = adminSessions.resolve(adminToken);
            if (admin.isPresent()) {
                return ResponseEntity.ok(new AuthValidationResponse(
                        true, admin.get().getId(), admin.get().getUsername(), "ROLE_ADMIN", admin.get().getUsername()));
            }
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new AuthValidationResponse(false, null, null, "ANONYMOUS", null));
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
                                true, customer.getId(), customer.getEmail(), "ROLE_CUSTOMER", customer.getFullName()));
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new AuthValidationResponse(false, null, null, "ANONYMOUS", null));
    }

    public record AuthValidationResponse(boolean authenticated, Long userId, String email, String role, String name) {}
}
