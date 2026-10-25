package com.example.platform.fee.api;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateFeeVersionRequest(
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @Pattern(regexp = "BRANCH|ATM|MOBILE|INTERNET|POS|CALL_CENTER|INTERNAL") String channelCode,
        @NotBlank @Pattern(regexp = "FIXED|PERCENTAGE") String feeType,
        @DecimalMin("0") @Digits(integer = 30, fraction = 8) BigDecimal fixedAmount,
        @DecimalMin("0") @Digits(integer = 8, fraction = 12) BigDecimal percentageRate,
        @DecimalMin("0") @Digits(integer = 30, fraction = 8) BigDecimal minimumAmount,
        @DecimalMin("0") @Digits(integer = 30, fraction = 8) BigDecimal maximumAmount,
        @NotNull LocalDate effectiveFrom,
        LocalDate effectiveTo) {}
