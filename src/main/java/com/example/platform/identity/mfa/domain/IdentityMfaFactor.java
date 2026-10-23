package com.example.platform.identity.mfa.domain;

import java.util.Objects;
import java.util.UUID;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "identity_mfa_factors")
public class IdentityMfaFactor {

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "secret_ciphertext", nullable = false, length = 2048)
    private String secretCiphertext;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private MfaFactorStatus status;

    @Column(name = "last_accepted_counter")
    private Long lastAcceptedCounter;

    @Column(name = "pending_expires_at", nullable = false)
    private Instant pendingExpiresAt;

    protected IdentityMfaFactor() {
    }

    private IdentityMfaFactor(UUID userId, String secretCiphertext, Instant pendingExpiresAt) {
        this.userId = Objects.requireNonNull(userId);
        this.secretCiphertext = Objects.requireNonNull(secretCiphertext);
        this.status = MfaFactorStatus.PENDING;
        this.pendingExpiresAt = Objects.requireNonNull(pendingExpiresAt);
    }

    public static IdentityMfaFactor pending(UUID userId, String encryptedSecret, Instant expiresAt) {
        return new IdentityMfaFactor(userId, encryptedSecret, expiresAt);
    }

    public void replacePendingSecret(String encryptedSecret, Instant expiresAt) {
        if (status == MfaFactorStatus.ENABLED) {
            throw new IllegalStateException("An enabled MFA factor cannot be replaced through enrollment");
        }
        this.secretCiphertext = Objects.requireNonNull(encryptedSecret);
        this.lastAcceptedCounter = null;
        this.pendingExpiresAt = Objects.requireNonNull(expiresAt);
    }

    public void enable(long acceptedCounter) {
        if (status != MfaFactorStatus.PENDING) {
            throw new IllegalStateException("Only a pending MFA factor can be enabled");
        }
        this.status = MfaFactorStatus.ENABLED;
        this.lastAcceptedCounter = acceptedCounter;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSecretCiphertext() {
        return secretCiphertext;
    }

    public MfaFactorStatus getStatus() {
        return status;
    }

    public Long getLastAcceptedCounter() {
        return lastAcceptedCounter;
    }

    public Instant getPendingExpiresAt() {
        return pendingExpiresAt;
    }
}
