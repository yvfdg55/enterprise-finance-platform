package com.example.platform.ledger.domain;

import java.math.BigDecimal;
import java.util.UUID;

public record LedgerLineRecord(
        UUID lineId,
        int lineNumber,
        UUID accountId,
        String currencyCode,
        LedgerLineSide side,
        BigDecimal amount,
        String reasonCode) {
}
