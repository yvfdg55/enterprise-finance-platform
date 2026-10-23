package com.example.platform.identity.application;

import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.domain.IdentityLifecycleReason;
import com.example.platform.identity.domain.IdentityUserStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityLifecycleAuditService {

    private final AuditEventService auditEvents;

    public IdentityLifecycleAuditService(AuditEventService auditEvents) {
        this.auditEvents = auditEvents;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(
            UUID targetUserId,
            IdentityUserStatus previousStatus,
            IdentityUserStatus newStatus,
            IdentityLifecycleReason reason) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || principal.getUserId().equals(targetUserId)) {
            throw new AccessDeniedException("A distinct verified identity actor is required");
        }
        auditEvents.record(AuditEventDraft.user(principal.getUserId(),
                "IDENTITY.USER_STATUS_CHANGED", "IDENTITY", targetUserId,
                "IDENTITY_USER", targetUserId, null, previousStatus.name(), newStatus.name(),
                AuditOutcome.SUCCESS, reason.name(), newStatus.name()));
    }
}
