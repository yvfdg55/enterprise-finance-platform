package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LoanApplicationRecord(
        UUID applicationId, String applicationNumber, UUID customerProfileId, UUID disbursementAccountId,
        String productCode, String currencyCode, BigDecimal requestedAmount, int termMonths, String purposeCode,
        LoanApplicationStatus status, UUID workflowRequestId, String idempotencyKeyHash, String requestHash,
        UUID createdByUserId, Instant createdAt, Instant updatedAt) { }
