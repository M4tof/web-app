package com.example.app.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;


@Entity
@Table(name = "users", schema = "app_auth")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "is_activated", nullable = false)
    private boolean isActivated = false;

    @Column(name = "activation_token_hash")
    private String activationTokenHash;

    @Column(name = "activation_expires_at")
    private Instant activationExpiresAt = Instant.now().plus(24, ChronoUnit.HOURS);

    @Column(name = "created_at")
    private Instant createdAt = Instant.now();

    @Column(name = "failed_login_attempts", nullable = false)
    private int failedLoginAttempts = 0;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "is_2fa_enabled", nullable = false)
    private boolean is2faEnabled = false;

    @Column(name = "is_banned", nullable = false)
    private boolean isBanned = false;

    @Column(name = "reset_token_hash", length = 64)
    private String resetTokenHash;

    @Column(name = "reset_expires_at")
    private Instant resetExpiresAt;

    @Column(name = "totp_secret", length = 32)
    private String totpSecret;


    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "user_roles",
            schema = "app_auth",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id")
    )
    private java.util.Set<Role> roles = new java.util.HashSet<>();

    public boolean isAdmin() {
        return roles.stream().anyMatch(r -> "ROLE_ADMIN".equals(r.getName()));
    }

    // Default constructor required by JPA
    public User() {}

    public User(String email, String passwordHash, String activationTokenHash) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.activationTokenHash = activationTokenHash;
    }

    // Getters & Setters
    public Long getId() { return id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public boolean isActivated() { return isActivated; }
    public void setActivated(boolean activated) { isActivated = activated; }
    public String getActivationTokenHash() { return activationTokenHash; }
    public void setActivationTokenHash(String activationTokenHash) { this.activationTokenHash = activationTokenHash; }
    public Instant getActivationExpiresAt() { return activationExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setActivationExpiresAt(Instant activationExpiresAt) {
        this.activationExpiresAt = activationExpiresAt;
    }
    public int getFailedLoginAttempts() { return failedLoginAttempts; }
    public void setFailedLoginAttempts(int failedLoginAttempts) { this.failedLoginAttempts = failedLoginAttempts; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }
    public boolean is2faEnabled() { return is2faEnabled; }
    public void set2faEnabled(boolean is2faEnabled) { this.is2faEnabled = is2faEnabled; }
    public String getResetTokenHash() { return resetTokenHash; }
    public void setResetTokenHash(String resetTokenHash) { this.resetTokenHash = resetTokenHash; }
    public Instant getResetExpiresAt() { return resetExpiresAt; }
    public void setResetExpiresAt(Instant resetExpiresAt) { this.resetExpiresAt = resetExpiresAt; }
    public String getTotpSecret() {return totpSecret;}
    public void setTotpSecret(String totpSecret) {this.totpSecret = totpSecret;}
    public Boolean isBanned() {return isBanned;}
    public void setBanned(boolean banned) { isBanned = banned; }
    public java.util.Set<Role> getRoles() { return roles; }
    public void setRoles(java.util.Set<Role> roles) { this.roles = roles; }

}