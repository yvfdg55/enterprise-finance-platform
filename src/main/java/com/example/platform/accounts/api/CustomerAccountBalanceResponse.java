package com.example.platform.accounts.api;

import java.math.BigDecimal;
import java.util.UUID;
import java.time.Instant;

public record CustomerAccountBalanceResponse(
        UUID accountId,
        String accountNumber,
        String currencyCode,
        BigDecimal accountingBalance,
        BigDecimal activeReservations,
        BigDecimal overdraftLimit,
        BigDecimal availableBalance,
        Instant calculatedAt,
        String balanceSource) {
}
