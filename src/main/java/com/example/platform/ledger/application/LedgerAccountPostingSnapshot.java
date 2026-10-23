package com.example.platform.ledger.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerLineSide;

public record LedgerAccountPostingSnapshot(
        UUID entryId,
        LedgerEntryStatus status,
        String currencyCode,
        String sourceCode,
        UUID sourceId,
        UUID reversalOfEntryId,
        UUID postedByUserId,
        Instant postedAt,
        UUID ledgerAccountId,
        LedgerLineSide side,
        BigDecimal amount,
        int matchingLineCount) {
}
