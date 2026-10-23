package com.example.platform.identity.authorization;

import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityAuthorizationAuditService {

    private final AuditEventService auditEvents;

    public IdentityAuthorizationAuditService(AuditEventService auditEvents) {
        this.auditEvents = auditEvents;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(
            IdentityAuthorizationAction action,
            UUID targetUserId,
            UUID roleId,
            UUID permissionId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("A verified identity actor is required for authorization changes");
        }

        String subjectType;
        UUID subjectId;
        UUID relatedSubjectId = null;
        switch (action) {
            case USER_CREATED, USER_ACTIVATED -> {
                subjectType = "IDENTITY_USER";
                subjectId = targetUserId;
            }
            case ROLE_CREATED -> {
                subjectType = "IDENTITY_ROLE";
                subjectId = roleId;
            }
            case PERMISSION_CREATED -> {
                subjectType = "IDENTITY_PERMISSION";
                subjectId = permissionId;
            }
            case USER_ROLE_ASSIGNED -> {
                subjectType = "IDENTITY_USER";
                subjectId = targetUserId;
                relatedSubjectId = roleId;
            }
            case ROLE_PERMISSION_GRANTED -> {
                subjectType = "IDENTITY_ROLE";
                subjectId = roleId;
                relatedSubjectId = permissionId;
            }
            default -> throw new IllegalStateException("Unsupported identity authorization event");
        }
        auditEvents.record(AuditEventDraft.user(principal.getUserId(),
                "IDENTITY.AUTHORIZATION." + action.name(), "IDENTITY", null,
                subjectType, subjectId, relatedSubjectId, null,
                action == IdentityAuthorizationAction.USER_ACTIVATED ? "ACTIVE" : null,
                AuditOutcome.SUCCESS, null, action.name()));
    }
}
