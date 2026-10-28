package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LoanPaymentResult(UUID paymentId, UUID installmentId, UUID ledgerEntryId,
        BigDecimal amount, BigDecimal principalAmount, BigDecimal interestAmount, String installmentStatus,
        Instant paidAt) { }
