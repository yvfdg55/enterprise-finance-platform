package com.example.platform.interest.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateInterestRateVersionRequest(
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotBlank @Pattern(regexp = "FIXED|TIERED") String rateType,
        @DecimalMin(value = "0") @Digits(integer = 8, fraction = 12) BigDecimal annualRate,
        @NotBlank @Pattern(regexp = "ACTUAL_365|ACTUAL_366|THIRTY_360") String dayCountBasis,
        @NotBlank @Pattern(regexp = "DAILY|MONTHLY") String accrualFrequency,
        @NotNull LocalDate effectiveFrom,
        LocalDate effectiveTo,
        @Valid List<InterestRateTierRequest> tiers) {

    public record InterestRateTierRequest(
            @Positive int tierOrder,
            @DecimalMin(value = "0") @Digits(integer = 30, fraction = 8) BigDecimal lowerBalance,
            @DecimalMin(value = "0") @Digits(integer = 30, fraction = 8) BigDecimal upperBalance,
            @NotNull @DecimalMin(value = "0") @Digits(integer = 8, fraction = 12) BigDecimal annualRate) {
    }
}
