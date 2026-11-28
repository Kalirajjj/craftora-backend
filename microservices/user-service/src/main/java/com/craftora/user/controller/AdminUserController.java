package com.craftora.user.controller;

import com.craftora.user.service.AdminSessionService;
import com.craftora.user.model.AdminUser;
import com.craftora.user.repository.AdminUserRepository;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {
    private final AdminUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AdminSessionService adminSessions;

    public AdminUserController(AdminUserRepository users, PasswordEncoder passwordEncoder,
                               AdminSessionService adminSessions) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.adminSessions = adminSessions;
    }

    @GetMapping
    public List<AdminUserResponse> getAllAdminUsers() {
        return users.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(this::toResponse)
                .toList();
    }

    @PostMapping
    public ResponseEntity<AdminUserResponse> createAdminUser(@RequestBody CreateAdminUserRequest request) {
        String username = request.username() == null ? "" : request.username().trim();
        String password = request.password() == null ? "" : request.password();

        String email = normaliseEmail(request.email());

        validateUsername(username);
        validateEmail(email);
        validatePassword(password);

        if (users.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username already exists.");
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another admin already uses that email.");
        }

        AdminUser user = new AdminUser(username, passwordEncoder.encode(password));
        user.setEmail(email);
        user.setNotifyNewOrders(request.notifyNewOrders() == null || request.notifyNewOrders());
        AdminUser saved = users.save(user);
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(saved));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AdminUserResponse> updateAdminUser(
            @PathVariable Long id,
            @RequestBody UpdateAdminUserRequest request) {
        AdminUser user = users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Admin user not found."));

        String username = request.username() == null ? "" : request.username().trim();
        validateUsername(username);

        if (!user.getUsername().equalsIgnoreCase(username) && users.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username already exists.");
        }
        user.setUsername(username);

        String email = normaliseEmail(request.email());
        validateEmail(email);
        users.findByEmailIgnoreCase(email)
                .filter(other -> !other.getId().equals(user.getId()))
                .ifPresent(other -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Another admin already uses that email.");
                });
        user.setEmail(email);
        if (request.notifyNewOrders() != null) {
            user.setNotifyNewOrders(request.notifyNewOrders());
        }

        String password = request.password() == null ? "" : request.password();
        if (!password.isEmpty()) {
            validatePassword(password);
            user.setPasswordHash(passwordEncoder.encode(password));
        }

        AdminUser saved = users.save(user);
        if (!password.isEmpty()) {
            adminSessions.revokeAll(saved.getId()); // new password: sign this admin out everywhere
        }
        return ResponseEntity.ok(toResponse(saved));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteAdminUser(@PathVariable Long id, Authentication authentication) {
        AdminUser user = users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Admin user not found."));

        if (authentication != null && user.getUsername().equalsIgnoreCase(authentication.getName())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot delete your own logged-in account.");
        }

        adminSessions.revokeAll(user.getId());
        users.delete(user);
        return ResponseEntity.noContent().build();
    }

    private void validateUsername(String username) {
        if (!username.matches("[A-Za-z0-9._-]{3,80}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Username must be 3–80 characters using letters, numbers, dots, underscores, or hyphens.");
        }
    }

    private static String normaliseEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private void validateEmail(String email) {
        if (email.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email is required.");
        }
        if (email.length() > 160 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
        }
    }

    private void validatePassword(String password) {
        if (password.length() < 12) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Password must be at least 12 characters.");
        }
    }

    private AdminUserResponse toResponse(AdminUser user) {
        return new AdminUserResponse(
                user.getId(),
                user.getUsername(),
                user.getRole(),
                user.isEnabled(),
                user.getEmail(),
                user.isNotifyNewOrders()
        );
    }

    /** Sends the error reason to the admin page as {"message": "..."} instead of a bare status. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException error) {
        String message = error.getReason() == null ? "Request failed." : error.getReason();
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", message));
    }

    public record CreateAdminUserRequest(String username, String password, String email, Boolean notifyNewOrders) {}
    public record UpdateAdminUserRequest(String username, String password, String email, Boolean notifyNewOrders) {}
    public record AdminUserResponse(Long id, String username, String role, boolean enabled,
                                    String email, boolean notifyNewOrders) {}
}
