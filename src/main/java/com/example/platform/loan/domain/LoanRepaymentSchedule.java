package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LoanRepaymentSchedule(UUID scheduleId, UUID applicationId, String currencyCode,
        BigDecimal principalAmount, int annualInterestRateBps, int installmentCount, LocalDate firstDueDate,
        BigDecimal totalInterest, BigDecimal totalPayable, UUID createdByUserId, Instant createdAt,
        List<LoanRepaymentInstallment> installments) { }
