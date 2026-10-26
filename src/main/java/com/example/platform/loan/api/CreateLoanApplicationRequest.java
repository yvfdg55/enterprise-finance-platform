package com.example.platform.loan.api;

import java.math.BigDecimal;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateLoanApplicationRequest(
        @NotNull @DecimalMin(value = "0.01") BigDecimal requestedAmount,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @Min(1) @Max(360) int requestedTermMonths,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }
