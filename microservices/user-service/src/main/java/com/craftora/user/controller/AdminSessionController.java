package com.craftora.user.controller;

import com.craftora.user.service.AdminSessionService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminSessionController {
    private final AdminSessionService adminSessions;

    public AdminSessionController(AdminSessionService adminSessions) {
        this.adminSessions = adminSessions;
    }

    /** Sign in: checks the password once and returns a session token for later requests. */
    @PostMapping("/session")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, String> body) {
        String username = body == null ? null : body.get("username");
        String password = body == null ? null : body.get("password");
        AdminSessionService.LoginResult result = adminSessions.login(username, password);
        return switch (result.status()) {
            case OK -> ResponseEntity.ok(Map.of(
                    "token", result.token(),
                    "username", result.admin().getUsername(),
                    // ISO-8601 in UTC (ends in "Z") so browsers in any timezone read it correctly.
                    "expiresAt", result.expiresAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toString()));
            case LOCKED -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("message", "Too many failed attempts. Please wait 15 minutes and try again."));
            default -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Incorrect username or password."));
        };
    }

    /** Who is signed in (also used to check that a stored session is still valid). */
    @GetMapping("/session")
    public ResponseEntity<Map<String, String>> verifyAdmin(Authentication authentication) {
        return ResponseEntity.ok(Map.of("username", authentication.getName()));
    }

    /** Sign out: revokes this session token. */
    @DeleteMapping("/session")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        adminSessions.logout(AdminSessionService.bearerToken(authHeader));
        return ResponseEntity.noContent().build();
    }
}
