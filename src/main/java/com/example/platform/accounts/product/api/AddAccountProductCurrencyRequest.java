package com.example.platform.accounts.product.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record AddAccountProductCurrencyRequest(
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currencyCode) {
}
