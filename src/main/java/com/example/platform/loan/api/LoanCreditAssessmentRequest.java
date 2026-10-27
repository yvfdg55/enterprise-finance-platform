package com.example.platform.loan.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

public record LoanCreditAssessmentRequest(
        @NotNull @DecimalMin("0.01") BigDecimal monthlyIncome,
        @NotNull @DecimalMin("0.00") BigDecimal monthlyObligations) { }
