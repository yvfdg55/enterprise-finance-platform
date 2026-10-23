package com.example.platform.ledger.domain;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record LedgerCurrencyPolicy(
        String currencyCode,
        int fractionDigits,
        RoundingMode roundingMode,
        UUID configuredByUserId,
        Instant configuredAt) {
}
