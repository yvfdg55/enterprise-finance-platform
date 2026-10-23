package com.example.platform.accounts.api;

import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CustomerAccountLedgerMappingRequest(
        @NotNull CustomerType accountType,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotNull UUID ledgerControlAccountId) {
}
