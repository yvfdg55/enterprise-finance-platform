package com.example.platform.audit.application;

import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.api.error.TraceIdFilter;
import com.example.platform.audit.domain.AuditActorMode;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditEventRecord;
import com.example.platform.audit.persistence.AuditEventRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import org.slf4j.MDC;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditEventService {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private final AuditEventRepository repository;

    public AuditEventService(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(AuditEventDraft draft) {
        return insert(draft);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID recordStandalone(AuditEventDraft draft) {
        return insert(draft);
    }

    private UUID insert(AuditEventDraft draft) {
        UUID actorId = switch (draft.actorMode()) {
            case USER -> draft.actorUserId();
            case CURRENT_USER -> currentUserId();
            case SYSTEM, ANONYMOUS -> null;
        };
        String actorType = switch (draft.actorMode()) {
            case USER, CURRENT_USER -> "USER";
            case SYSTEM -> "SYSTEM";
            case ANONYMOUS -> "ANONYMOUS";
        };
        String requestId = validMdcTraceId();
        String correlationId = draft.correlationId() != null
                ? draft.correlationId()
                : requestId != null ? requestId : UUID.randomUUID().toString();
        UUID eventId = UUID.randomUUID();
        repository.insert(new AuditEventRecord(eventId, draft.eventType(), null, actorType, actorId,
                draft.source(), requestId, correlationId, draft.operationId(), draft.subjectType(),
                draft.subjectId(), draft.relatedSubjectId(), draft.previousState(), draft.newState(),
                draft.outcome(), draft.reasonCode(), draft.resultCode()));
        return eventId;
    }

    private UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("A verified identity actor is required for audit events");
        }
        return principal.getUserId();
    }

    private String validMdcTraceId() {
        String requestId = MDC.get(TraceIdFilter.MDC_KEY);
        if (requestId == null) {
            return null;
        }
        if (!SAFE_ID.matcher(requestId).matches()) {
            throw new IllegalStateException("The request trace ID is not a safe audit identifier");
        }
        return requestId;
    }
}
