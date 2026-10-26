package com.example.platform.deposit.application;

import java.math.BigDecimal;
import java.util.UUID;

public record OpenTermDepositCommand(
        UUID customerAccountId,
        UUID rateVersionId,
        BigDecimal principalAmount,
        int termDays,
        String idempotencyKey) {
}
