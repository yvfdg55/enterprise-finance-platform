package com.example.platform.transfer.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record InternalTransferRecord(
        UUID transferId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        String currencyCode,
        InternalTransferStatus status,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        Instant processingStartedAt,
        Instant completedAt,
        Instant failedAt,
        String failureCode,
        UUID sourceReservationId,
        UUID debitLedgerEntryId,
        UUID creditLedgerEntryId) {
}
