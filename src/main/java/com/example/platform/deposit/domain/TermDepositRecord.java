package com.example.platform.deposit.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.UUID;

public record TermDepositRecord(
        UUID depositId,
        UUID customerAccountId,
        UUID ownerIdentityUserId,
        UUID rateVersionId,
        BigDecimal principalAmount,
        BigDecimal annualRate,
        String dayCountBasis,
        String currencyCode,
        int termDays,
        LocalDate startDate,
        LocalDate maturityDate,
        TermDepositStatus status,
        String idempotencyKeyHash,
        String requestHash,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {
}
