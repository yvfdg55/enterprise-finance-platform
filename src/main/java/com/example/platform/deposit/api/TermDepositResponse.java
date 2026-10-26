package com.example.platform.deposit.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.example.platform.deposit.domain.TermDepositRecord;

public record TermDepositResponse(
        UUID depositId,
        UUID customerAccountId,
        UUID rateVersionId,
        BigDecimal principalAmount,
        BigDecimal annualRate,
        String dayCountBasis,
        String currencyCode,
        int termDays,
        LocalDate startDate,
        LocalDate maturityDate,
        String status,
        String fundingState,
        BigDecimal projectedInterest,
        Instant createdAt,
        Instant updatedAt) {
    public static TermDepositResponse from(TermDepositRecord deposit, BigDecimal projectedInterest) {
        return new TermDepositResponse(deposit.depositId(), deposit.customerAccountId(), deposit.rateVersionId(),
                deposit.principalAmount(), deposit.annualRate(), deposit.dayCountBasis(), deposit.currencyCode(),
                deposit.termDays(), deposit.startDate(), deposit.maturityDate(), deposit.status().name(),
                deposit.status().name().equals("DRAFT") ? "UNFUNDED" : "FUNDED", projectedInterest,
                deposit.createdAt(), deposit.updatedAt());
    }
}
