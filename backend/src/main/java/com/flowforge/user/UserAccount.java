package com.flowforge.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "users")
public class UserAccount {
    @Id
    private UUID id;
    private String email;
    private String normalizedEmail;
    private String passwordHash;
    private String displayName;
    private String avatarKey;
    private String status;
    private LocalDateTime emailVerifiedAt;
    private int failedLoginCount;
    private LocalDateTime lockedUntil;
    @Column(updatable = false)
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    protected UserAccount() {}

    public UserAccount(String email, String normalizedEmail, String passwordHash, String displayName) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.normalizedEmail = normalizedEmail;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.status = "PENDING";
        this.createdAt = now();
        this.updatedAt = createdAt;
    }

    public UUID id() { return id; }
    public String email() { return email; }
    public String displayName() { return displayName; }
    public String passwordHash() { return passwordHash; }
    public String status() { return status; }
    public String avatarKey() { return avatarKey; }
    public boolean verified() { return emailVerifiedAt != null; }
    public boolean active() { return "ACTIVE".equals(status); }
    public boolean locked() { return lockedUntil != null && lockedUntil.isAfter(now()); }

    public void verify() {
        if ("PENDING".equals(status)) status = "ACTIVE";
        emailVerifiedAt = now();
        updatedAt = emailVerifiedAt;
    }

    public void failedLogin() {
        if (++failedLoginCount >= 5) {
            lockedUntil = now().plusMinutes(15);
            failedLoginCount = 0;
        }
        updatedAt = now();
    }

    public void successfulLogin() {
        failedLoginCount = 0;
        lockedUntil = null;
        updatedAt = now();
    }

    public void changePassword(String hash) {
        passwordHash = hash;
        successfulLogin();
    }

    public void rename(String name) {
        displayName = name;
        updatedAt = now();
    }

    public void changeAvatar(String key) {
        avatarKey = key;
        updatedAt = now();
    }

    public void changeStatus(boolean enabled) {
        status = enabled ? (verified() ? "ACTIVE" : "PENDING") : "DISABLED";
        updatedAt = now();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
