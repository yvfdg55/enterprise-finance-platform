package com.example.platform.ledger.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.platform.ledger.domain.LedgerLineSide;

public record JournalLineDraft(
        UUID accountId,
        LedgerLineSide side,
        BigDecimal amount,
        String reasonCode) {
}
