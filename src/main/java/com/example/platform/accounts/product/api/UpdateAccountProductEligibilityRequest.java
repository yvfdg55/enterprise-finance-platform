package com.example.platform.accounts.product.api;

import java.util.Set;

import com.example.platform.customer.domain.CustomerType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record UpdateAccountProductEligibilityRequest(
        @NotNull Set<@NotNull CustomerType> customerTypes) {
}
