package com.example.platform.identity.authorization;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "identity_authorization_audit")
public class IdentityAuthorizationAuditEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "actor_user_id", nullable = false, updatable = false)
    private UUID actorUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 64)
    private IdentityAuthorizationAction action;

    @Column(name = "target_user_id", updatable = false)
    private UUID targetUserId;

    @Column(name = "role_id", updatable = false)
    private UUID roleId;

    @Column(name = "permission_id", updatable = false)
    private UUID permissionId;

    @Column(name = "trace_id", updatable = false, length = 64)
    private String traceId;

    @Column(name = "occurred_at", nullable = false, insertable = false, updatable = false)
    private Instant occurredAt;

    protected IdentityAuthorizationAuditEntry() {
    }

    IdentityAuthorizationAuditEntry(
            UUID actorUserId,
            IdentityAuthorizationAction action,
            UUID targetUserId,
            UUID roleId,
            UUID permissionId,
            String traceId) {
        this.actorUserId = actorUserId;
        this.action = action;
        this.targetUserId = targetUserId;
        this.roleId = roleId;
        this.permissionId = permissionId;
        this.traceId = traceId;
    }
}
