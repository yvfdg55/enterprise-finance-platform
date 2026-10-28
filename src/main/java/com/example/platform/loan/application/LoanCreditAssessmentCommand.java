package com.example.platform.loan.application;

import java.math.BigDecimal;

public record LoanCreditAssessmentCommand(BigDecimal monthlyIncome, BigDecimal monthlyObligations) { }
