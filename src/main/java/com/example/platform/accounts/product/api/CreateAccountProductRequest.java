package com.example.platform.accounts.product.api;

import java.math.BigDecimal;

import com.example.platform.accounts.product.domain.AccountProductType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateAccountProductRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String productCode,
        @NotNull AccountProductType productType,
        @NotBlank @Size(max = 160) String nameEn,
        @NotBlank @Size(max = 160) String nameAr,
        @Size(max = 10000) String descriptionEn,
        @Size(max = 10000) String descriptionAr,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal minimumBalance,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal maximumBalance,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal dailyCreditLimit,
        @DecimalMin(value = "0", inclusive = true) @Digits(integer = 30, fraction = 8)
        BigDecimal dailyDebitLimit,
        @jakarta.validation.constraints.Min(0)
        Integer dailyTransactionCountLimit) {
}
