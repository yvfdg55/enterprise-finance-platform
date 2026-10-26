package com.example.platform.transactionengine.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.transactionengine.domain.FinancialOperationRecord;

public record FinancialOperationResponse(
        UUID operationId,
        String operationType,
        String status,
        String sourceType,
        UUID sourceId,
        String referenceType,
        UUID referenceId,
        UUID customerAccountId,
        BigDecimal amount,
        String currencyCode,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant failedAt,
        Instant reversedAt,
        UUID ledgerEntryId,
        UUID reservationId,
        UUID reversalEntryId,
        String resultCode,
        String failureCode,
        String channelCode) {
    public static FinancialOperationResponse from(FinancialOperationRecord operation) {
        return new FinancialOperationResponse(operation.operationId(), operation.operationType(), operation.status().name(),
                operation.sourceType(), operation.sourceId(), operation.referenceType(), operation.referenceId(),
                operation.customerAccountId(), operation.amount(), operation.currencyCode(), operation.createdAt(),
                operation.updatedAt(), operation.completedAt(), operation.failedAt(), operation.reversedAt(),
                operation.ledgerEntryId(), operation.reservationId(), operation.reversalEntryId(), operation.resultCode(),
                operation.failureCode(), operation.channelCode());
    }
}
