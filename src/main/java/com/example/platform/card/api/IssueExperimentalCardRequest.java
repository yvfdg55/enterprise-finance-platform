package com.example.platform.card.api;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record IssueExperimentalCardRequest(
        @NotNull UUID customerAccountId,
        @NotBlank @Pattern(regexp = "DIGITAL|VIRTUAL") String cardType,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) {
}
