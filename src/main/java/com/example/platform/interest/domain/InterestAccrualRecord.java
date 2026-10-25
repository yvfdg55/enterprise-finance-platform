package com.example.platform.interest.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record InterestAccrualRecord(UUID accrualId, UUID accountId, UUID snapshotId,
        String currencyCode, LocalDate periodStart, LocalDate periodEnd, BigDecimal baseAmount,
        BigDecimal annualRate, String dayCountBasis, BigDecimal dayCount, BigDecimal interestAmount,
        String status, Instant calculatedAt, UUID calculatedByUserId) {
}
