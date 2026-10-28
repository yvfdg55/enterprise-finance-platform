package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record LoanRepaymentInstallment(UUID installmentId, int installmentNumber, LocalDate dueDate,
        BigDecimal principalDue, BigDecimal interestDue, BigDecimal totalDue, String status) { }
