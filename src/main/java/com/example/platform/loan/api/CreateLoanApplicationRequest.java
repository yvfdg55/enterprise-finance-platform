package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateLoanApplicationRequest(
        @NotNull UUID customerProfileId,
        UUID disbursementAccountId,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String productCode,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotNull @DecimalMin("0.01") BigDecimal requestedAmount,
        @Min(1) @Max(600) int termMonths,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String purposeCode,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }
