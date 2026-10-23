package com.example.platform.identity.mfa.application;

import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import org.springframework.stereotype.Component;

@Component
public class MfaSecurityAuditLogger {

    private final AuditEventService auditEvents;

    public MfaSecurityAuditLogger(AuditEventService auditEvents) {
        this.auditEvents = auditEvents;
    }

    public void record(Event event, UUID userId) {
        AuditOutcome outcome = switch (event) {
            case LOGIN_FAILED -> AuditOutcome.FAILURE;
            case LOGIN_CHALLENGE_REJECTED, RATE_LIMITED, LOGIN_RATE_LIMITED -> AuditOutcome.DENIED;
            default -> AuditOutcome.SUCCESS;
        };
        String domain = switch (event) {
            case LOGIN_SUCCEEDED, LOGIN_FAILED, LOGOUT_SUCCEEDED, LOGIN_RATE_LIMITED -> "AUTH";
            default -> "MFA";
        };
        String source = domain.equals("AUTH") ? "IDENTITY_AUTH" : "IDENTITY_MFA";
        String eventType = "IDENTITY." + domain + "." + event.name();
        String reason = outcome == AuditOutcome.SUCCESS ? null : event.name();
        if (userId == null) {
            auditEvents.recordStandalone(AuditEventDraft.anonymous(eventType, source,
                    null, null, outcome, reason, event.name()));
        } else {
            auditEvents.recordStandalone(AuditEventDraft.user(userId, eventType, source, userId,
                    "IDENTITY_USER", userId, null, null, null, outcome, reason, event.name()));
        }
    }

    public enum Event {
        ENROLLMENT_STARTED,
        MFA_ENABLED,
        LOGIN_CHALLENGE_ISSUED,
        LOGIN_CHALLENGE_REJECTED,
        LOGIN_MFA_SUCCEEDED,
        RECOVERY_CODE_USED,
        RATE_LIMITED,
        LOGIN_SUCCEEDED,
        LOGIN_FAILED,
        LOGIN_RATE_LIMITED,
        LOGOUT_SUCCEEDED,
        MFA_ENROLLMENT_REQUIRED
    }
}
