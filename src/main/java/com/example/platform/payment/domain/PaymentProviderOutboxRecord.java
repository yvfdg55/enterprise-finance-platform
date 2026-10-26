package com.example.platform.payment.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentProviderOutboxRecord(
        UUID outboxId,
        UUID paymentId,
        String providerCode,
        String eventType,
        String idempotencyKeyHash,
        String payloadDigest,
        String status,
        int attempts,
        Instant nextAttemptAt,
        Instant lastAttemptAt,
        Instant sentAt,
        String failureCode,
        Instant createdAt,
        Instant updatedAt) {
}
