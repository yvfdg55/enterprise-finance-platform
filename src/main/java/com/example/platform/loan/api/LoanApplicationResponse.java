package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.loan.domain.LoanApplicationRecord;

public record LoanApplicationResponse(UUID applicationId, String applicationNumber, UUID customerProfileId,
        UUID disbursementAccountId, String productCode, String currencyCode, BigDecimal requestedAmount,
        int termMonths, String purposeCode, String status, UUID workflowRequestId, Instant createdAt, Instant updatedAt) {
    public static LoanApplicationResponse from(LoanApplicationRecord r) {
        return new LoanApplicationResponse(r.applicationId(), r.applicationNumber(), r.customerProfileId(),
                r.disbursementAccountId(), r.productCode(), r.currencyCode(), r.requestedAmount(), r.termMonths(),
                r.purposeCode(), r.status().name(), r.workflowRequestId(), r.createdAt(), r.updatedAt());
    }
}
