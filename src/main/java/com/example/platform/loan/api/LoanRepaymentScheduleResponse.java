package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.platform.loan.domain.LoanRepaymentSchedule;

public record LoanRepaymentScheduleResponse(UUID scheduleId, UUID applicationId, String currencyCode,
        BigDecimal principalAmount, int annualInterestRateBps, int installmentCount, LocalDate firstDueDate,
        BigDecimal totalInterest, BigDecimal totalPayable, Instant createdAt, List<Installment> installments) {
    public record Installment(UUID installmentId, int installmentNumber, LocalDate dueDate,
            BigDecimal principalDue, BigDecimal interestDue, BigDecimal totalDue, String status) { }
    public static LoanRepaymentScheduleResponse from(LoanRepaymentSchedule s) {
        return new LoanRepaymentScheduleResponse(s.scheduleId(), s.applicationId(), s.currencyCode(), s.principalAmount(),
                s.annualInterestRateBps(), s.installmentCount(), s.firstDueDate(), s.totalInterest(), s.totalPayable(),
                s.createdAt(), s.installments().stream().map(i -> new Installment(i.installmentId(), i.installmentNumber(),
                        i.dueDate(), i.principalDue(), i.interestDue(), i.totalDue(), i.status())).toList());
    }
}
