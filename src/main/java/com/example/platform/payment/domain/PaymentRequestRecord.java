package com.example.platform.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentRequestRecord(
        UUID paymentId,
        UUID customerAccountId,
        UUID operationId,
        BigDecimal amount,
        String currencyCode,
        String channelCode,
        PaymentRequestStatus status,
        String providerCode,
        String providerReference,
        String idempotencyKeyHash,
        String requestHash,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant failedAt,
        String failureCode) {
}
