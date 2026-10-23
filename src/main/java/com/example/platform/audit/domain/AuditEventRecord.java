package com.example.platform.audit.domain;

import java.time.Instant;
import java.util.UUID;

public record AuditEventRecord(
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
}
