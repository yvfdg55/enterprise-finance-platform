package com.example.platform.deposit.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record OpenTermDepositRequest(
        @NotNull UUID customerAccountId,
        @NotNull UUID rateVersionId,
        @NotNull @DecimalMin(value = "0.01") BigDecimal principalAmount,
        @Min(1) int termDays,
        @NotNull @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) {
}
