package com.example.platform.transactionengine.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FinancialOperationRecord(
        UUID operationId,
        String operationType,
        FinancialOperationStatus status,
        String sourceType,
        UUID sourceId,
        String referenceType,
        UUID referenceId,
        UUID recoveryOfOperationId,
        UUID customerAccountId,
        BigDecimal amount,
        String currencyCode,
        boolean requiresAvailableFunds,
        String requestFingerprint,
        UUID createdByUserId,
        int attemptCount,
        Instant createdAt,
        Instant updatedAt,
        Instant processingStartedAt,
        Instant completedAt,
        Instant failedAt,
        Instant reversedAt,
        UUID ledgerEntryId,
        UUID reservationId,
        UUID reversalEntryId,
        String resultCode,
        String failureCode,
        String channelCode) {
}
