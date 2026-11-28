package com.craftora.user.model;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class AdminUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 80)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 30)
    private String role = "ADMIN";

    @Column(nullable = false)
    private boolean enabled = true;

    /** Work email of this admin (stored lower-case). Used for store notifications such as new orders. */
    @Column(unique = true, length = 160)
    private String email;

    /** Whether this admin gets an email for every new order. Null (older rows) counts as yes. */
    @Column(name = "notify_new_orders")
    private Boolean notifyNewOrders = true;

    protected AdminUser() {}

    public AdminUser(String username, String passwordHash) {
        this.username = username;
        this.passwordHash = passwordHash;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public boolean isNotifyNewOrders() { return notifyNewOrders == null || notifyNewOrders; }
    public void setNotifyNewOrders(boolean notifyNewOrders) { this.notifyNewOrders = notifyNewOrders; }
}
