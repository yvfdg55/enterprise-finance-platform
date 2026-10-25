package com.example.platform.transactionengine.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.platform.transactionengine.domain.BankingChannel;

/** Safe metadata and an opaque digest of any operation-specific payload; no raw free-form payload is accepted. */
public record FinancialOperationCommand(
        String operationType,
        String sourceType,
        UUID sourceId,
        String referenceType,
        UUID referenceId,
        UUID customerAccountId,
        BigDecimal amount,
        String currencyCode,
        boolean requiresAvailableFunds,
        String requestFingerprint,
        String idempotencyKey,
        String channelCode) {

    public FinancialOperationCommand(String operationType, String sourceType, UUID sourceId,
            String referenceType, UUID referenceId, UUID customerAccountId, BigDecimal amount,
            String currencyCode, boolean requiresAvailableFunds, String requestFingerprint,
            String idempotencyKey) {
        this(operationType, sourceType, sourceId, referenceType, referenceId, customerAccountId, amount,
                currencyCode, requiresAvailableFunds, requestFingerprint, idempotencyKey,
                BankingChannel.INTERNAL.name());
    }
}
