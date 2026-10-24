package com.craftora.craftora_backend.controller;

import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.craftora.craftora_backend.model.AdminUser;
import com.craftora.craftora_backend.repository.AdminUserRepository;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {
    private final AdminUserRepository users;
    private final PasswordEncoder passwordEncoder;

    public AdminUserController(AdminUserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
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

        validateUsername(username);
        validatePassword(password);

        if (users.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username already exists.");
        }

        AdminUser user = new AdminUser(username, passwordEncoder.encode(password), password);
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

        String password = request.password() == null ? "" : request.password();
        if (!password.isEmpty()) {
            validatePassword(password);
            user.setPasswordHash(passwordEncoder.encode(password));
            user.setPlainPassword(password);
        }

        AdminUser saved = users.save(user);
        return ResponseEntity.ok(toResponse(saved));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteAdminUser(@PathVariable Long id, Authentication authentication) {
        AdminUser user = users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Admin user not found."));

        if (authentication != null && user.getUsername().equalsIgnoreCase(authentication.getName())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot delete your own logged-in account.");
        }

        users.delete(user);
        return ResponseEntity.noContent().build();
    }

    private void validateUsername(String username) {
        if (!username.matches("[A-Za-z0-9._-]{3,80}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Username must be 3–80 characters using letters, numbers, dots, underscores, or hyphens.");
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
                user.getPlainPassword(),
                user.isEnabled()
        );
    }

    public record CreateAdminUserRequest(String username, String password) {}
    public record UpdateAdminUserRequest(String username, String password) {}
    public record AdminUserResponse(Long id, String username, String role, String password, boolean enabled) {}
}
