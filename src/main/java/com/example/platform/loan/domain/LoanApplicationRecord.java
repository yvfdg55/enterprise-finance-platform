package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LoanApplicationRecord(
        UUID loanApplicationId,
        UUID ownerIdentityUserId,
        BigDecimal requestedAmount,
        String currencyCode,
        int requestedTermMonths,
        UUID workflowRequestId,
        String idempotencyKeyHash,
        String requestHash,
        UUID createdByUserId,
        Instant createdAt) { }
