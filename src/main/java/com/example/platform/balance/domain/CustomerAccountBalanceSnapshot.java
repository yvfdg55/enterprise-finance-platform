package com.example.platform.balance.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerAccountBalanceSnapshot(
        UUID accountId,
        String currencyCode,
        BigDecimal accountingBalance,
        BigDecimal activeReservations,
        BigDecimal overdraftLimit,
        BigDecimal availableBalance,
        Instant calculatedAt) {
}
