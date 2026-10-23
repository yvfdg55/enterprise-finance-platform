package com.example.platform.audit.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.audit.domain.AuditEventRecord;
import com.example.platform.audit.domain.AuditOutcome;

public record AuditEventResponse(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        String actorType,
        UUID actorUserId,
        String source,
        String requestId,
        String correlationId,
        UUID operationId,
        String subjectType,
        UUID subjectId,
        UUID relatedSubjectId,
        String previousState,
        String newState,
        AuditOutcome outcome,
        String reasonCode,
        String resultCode) {

    public static AuditEventResponse from(AuditEventRecord event) {
        return new AuditEventResponse(event.eventId(), event.eventType(), event.occurredAt(),
                event.actorType(), event.actorUserId(), event.source(), event.requestId(),
                event.correlationId(), event.operationId(), event.subjectType(), event.subjectId(),
                event.relatedSubjectId(), event.previousState(), event.newState(), event.outcome(),
                event.reasonCode(), event.resultCode());
    }
}
