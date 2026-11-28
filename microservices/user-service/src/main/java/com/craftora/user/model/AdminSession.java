package com.craftora.user.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * A signed-in admin. Only the SHA-256 hash of the session token is stored, so a database leak
 * doesn't expose usable tokens. Replaces sending the admin password with every request (HTTP Basic).
 */
@Entity
@Table(name = "admin_sessions")
public class AdminSession {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "admin_id", nullable = false)
    private AdminUser admin;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    protected AdminSession() {}

    public AdminSession(AdminUser admin, String tokenHash, LocalDateTime expiresAt) {
        this.admin = admin;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public AdminUser getAdmin() { return admin; }
    public String getTokenHash() { return tokenHash; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
