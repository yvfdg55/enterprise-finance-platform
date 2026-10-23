package com.example.platform.identity.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;

@Entity
@Table(name = "identity_users")
public class IdentityUser {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private IdentityUserStatus status = IdentityUserStatus.PENDING_ACTIVATION;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "login_id", length = 128)
    private String loginId;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @ManyToMany
    @JoinTable(name = "identity_user_roles",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<IdentityRole> roles = new HashSet<>();

    protected IdentityUser() {
    }

    public static IdentityUser pendingUser() {
        return new IdentityUser();
    }

    public static IdentityUser pendingUser(String loginId, String passwordHash) {
        IdentityUser user = new IdentityUser();
        user.loginId = Objects.requireNonNull(loginId);
        user.passwordHash = Objects.requireNonNull(passwordHash);
        return user;
    }

    public UUID getId() {
        return id;
    }

    public IdentityUserStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getLoginId() {
        return loginId;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Set<IdentityRole> getRoles() {
        return Collections.unmodifiableSet(roles);
    }

    public void assignRole(IdentityRole role) {
        roles.add(Objects.requireNonNull(role));
    }

    public void changeStatus(IdentityUserStatus newStatus) {
        IdentityUserStatus requestedStatus = Objects.requireNonNull(newStatus);
        if (!status.canTransitionTo(requestedStatus)) {
            throw new IdentityUserStatusTransitionException(status, requestedStatus);
        }
        this.status = requestedStatus;
    }
}
