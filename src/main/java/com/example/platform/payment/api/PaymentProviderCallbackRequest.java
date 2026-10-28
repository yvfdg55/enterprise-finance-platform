package com.example.platform.payment.api;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record PaymentProviderCallbackRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") String providerEventId,
        @NotNull UUID paymentId,
        @NotBlank @Pattern(regexp = "[a-fA-F0-9]{64}") String payloadDigest,
        @NotBlank String signature) {
}
