package com.example.platform.accounts.domain;

import java.math.BigDecimal;
import java.util.UUID;

public record CustomerAccountLedgerMovementRecord(
        UUID movementId,
        UUID accountId,
        UUID ledgerEntryId,
        UUID reversalOfMovementId,
        String currencyCode,
        String side,
        BigDecimal amount) {
}
