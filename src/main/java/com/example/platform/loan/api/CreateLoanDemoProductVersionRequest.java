package com.example.platform.loan.api;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateLoanDemoProductVersionRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,47}") String productCode,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal minimumPrincipal,
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal maximumPrincipal,
        @Positive int minimumTermMonths,
        @Positive int maximumTermMonths,
        @NotNull @Digits(integer = 1, fraction = 8) BigDecimal annualRate,
        @NotNull @Digits(integer = 1, fraction = 8) BigDecimal originationFeeRate) {
}
