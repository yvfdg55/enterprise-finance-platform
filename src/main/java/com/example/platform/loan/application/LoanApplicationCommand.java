package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.util.UUID;

public record LoanApplicationCommand(UUID customerProfileId, UUID disbursementAccountId, String productCode,
        String currencyCode, BigDecimal requestedAmount, int termMonths, String purposeCode,
        String idempotencyKey) { }
