package com.example.platform.accounts.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerAccountStatementEntry(
        UUID movementId,
        UUID ledgerEntryId,
        UUID reversalOfMovementId,
        String currencyCode,
        String side,
        BigDecimal amount,
        Instant postedAt,
        String status,
        String sourceCode,
        String reasonCode,
        UUID reversalOfEntryId) {
}
