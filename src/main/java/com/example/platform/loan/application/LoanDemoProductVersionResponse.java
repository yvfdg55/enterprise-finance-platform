package com.example.platform.loan.application;

import java.math.BigDecimal;

public record LoanDemoProductVersionResponse(
        String productCode,
        int version,
        String currencyCode,
        BigDecimal minimumPrincipal,
        BigDecimal maximumPrincipal,
        int minimumTermMonths,
        int maximumTermMonths,
        BigDecimal annualRate,
        BigDecimal originationFeeRate,
        boolean demoOnly,
        String configurationReference) {
}
