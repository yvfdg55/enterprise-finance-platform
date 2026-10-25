package com.example.platform.accounts.api;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record OpenCustomerAccountRequest(
        @NotNull UUID customerProfileId,
        @NotNull UUID productId,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String baseCurrency,
        @NotNull UUID approvedWorkflowRequestId,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String reasonCode,
        UUID openingBranchId) {

    public OpenCustomerAccountRequest(UUID customerProfileId, UUID productId, String baseCurrency,
            UUID approvedWorkflowRequestId, String reasonCode) {
        this(customerProfileId, productId, baseCurrency, approvedWorkflowRequestId, reasonCode, null);
    }
}
