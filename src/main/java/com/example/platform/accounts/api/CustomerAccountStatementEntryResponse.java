package com.example.platform.accounts.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountStatementEntry;

public record CustomerAccountStatementEntryResponse(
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

    public static CustomerAccountStatementEntryResponse from(CustomerAccountStatementEntry entry) {
        return new CustomerAccountStatementEntryResponse(entry.movementId(), entry.ledgerEntryId(),
                entry.reversalOfMovementId(), entry.currencyCode(), entry.side(), entry.amount(), entry.postedAt(),
                entry.status(), entry.sourceCode(), entry.reasonCode(), entry.reversalOfEntryId());
    }
}
