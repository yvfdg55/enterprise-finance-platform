package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.loan.domain.LoanCreditAssessmentRecord;

public record LoanCreditAssessmentResponse(UUID assessmentId, UUID applicationId, BigDecimal monthlyIncome,
        BigDecimal monthlyObligations, BigDecimal requestedAmount, BigDecimal debtToIncomeRatio, int score,
        String riskBand, String outcome, String approvalTier, BigDecimal maximumApprovedAmount,
        UUID assessedByUserId, Instant assessedAt, String rationaleCode) {
    public static LoanCreditAssessmentResponse from(LoanCreditAssessmentRecord r) {
        return new LoanCreditAssessmentResponse(r.assessmentId(), r.applicationId(), r.monthlyIncome(),
                r.monthlyObligations(), r.requestedAmount(), r.debtToIncomeRatio(), r.score(), r.riskBand(),
                r.outcome(), r.approvalTier(), r.maximumApprovedAmount(), r.assessedByUserId(), r.assessedAt(),
                r.rationaleCode());
    }
}
