package com.example.platform.accounts.api;

import java.math.BigDecimal;
import java.util.UUID;

public record CustomerAccountBalanceResponse(
        UUID accountId,
        String accountNumber,
        String currencyCode,
        BigDecimal accountingBalance,
        String balanceSource) {
}
