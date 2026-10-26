package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.workflow.api.WorkflowRequestResponse;

public record LoanApplicationResponse(
        UUID loanApplicationId,
        BigDecimal requestedAmount,
        String currencyCode,
        int requestedTermMonths,
        String applicationStatus,
        UUID workflowRequestId,
        Instant createdAt) {
    public static LoanApplicationResponse from(LoanApplicationRecord record, WorkflowRequestResponse workflow) {
        return new LoanApplicationResponse(record.loanApplicationId(), record.requestedAmount(),
                record.currencyCode(), record.requestedTermMonths(), workflow.status().name(),
                record.workflowRequestId(), record.createdAt());
    }
}
