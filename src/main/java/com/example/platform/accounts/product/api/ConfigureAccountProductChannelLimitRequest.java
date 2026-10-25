package com.example.platform.accounts.product.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ConfigureAccountProductChannelLimitRequest(
        @NotBlank @Pattern(regexp = "[A-Z_]{3,20}") String channelCode,
        UUID branchId,
        @NotBlank @Pattern(regexp = "(CREDIT|DEBIT|ANY)") String operationType,
        BigDecimal dailyCreditLimit,
        BigDecimal dailyDebitLimit,
        @Max(2_000_000_000) Integer dailyTransactionCountLimit) {
}
