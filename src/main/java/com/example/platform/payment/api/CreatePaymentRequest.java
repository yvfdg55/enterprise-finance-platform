package com.example.platform.payment.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreatePaymentRequest(
        @NotNull UUID customerAccountId,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_.-]{0,63}") String channelCode,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey,
        @NotBlank String requestFingerprint) {
}
