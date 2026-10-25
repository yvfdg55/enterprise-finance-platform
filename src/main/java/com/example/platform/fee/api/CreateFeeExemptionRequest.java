package com.example.platform.fee.api;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateFeeExemptionRequest(@NotNull UUID accountId, @NotNull UUID productId,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @Pattern(regexp = "BRANCH|ATM|MOBILE|INTERNET|POS|CALL_CENTER|INTERNAL") String channelCode,
        @NotNull LocalDate effectiveFrom, LocalDate effectiveTo, @NotBlank String reasonCode) {}
