package com.example.platform.audit.domain;

import java.time.Instant;
import java.util.UUID;

public record AuditSearchCriteria(
        String eventType,
        UUID actorUserId,
        Instant from,
        Instant to,
        String correlationId,
        String requestId,
        int page,
        int size) {
}
