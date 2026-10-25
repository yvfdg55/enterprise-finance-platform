package com.example.platform.fee.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateFeeQuoteRequest(@NotNull UUID accountId, @NotNull UUID operationId,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotBlank @Pattern(regexp = "BRANCH|ATM|MOBILE|INTERNET|POS|CALL_CENTER|INTERNAL") String channelCode,
        @NotNull @DecimalMin("0") @Digits(integer = 30, fraction = 8) BigDecimal baseAmount) {}
