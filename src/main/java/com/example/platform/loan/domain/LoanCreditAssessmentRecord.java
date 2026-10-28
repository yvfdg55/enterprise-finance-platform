package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LoanCreditAssessmentRecord(UUID assessmentId, UUID applicationId, BigDecimal monthlyIncome,
        BigDecimal monthlyObligations, BigDecimal requestedAmount, BigDecimal debtToIncomeRatio, int score,
        String riskBand, String outcome, String approvalTier, BigDecimal maximumApprovedAmount,
        UUID assessedByUserId, Instant assessedAt, String rationaleCode) { }
