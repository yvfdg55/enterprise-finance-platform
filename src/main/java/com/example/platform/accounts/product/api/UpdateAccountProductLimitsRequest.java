package com.example.platform.accounts.product.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;

public record UpdateAccountProductLimitsRequest(
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal dailyCreditLimit,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal dailyDebitLimit,
        @Min(0)
        Integer dailyTransactionCountLimit,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal monthlyCreditLimit,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal monthlyDebitLimit,
        @Min(0)
        Integer monthlyTransactionCountLimit) {
}
