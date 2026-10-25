package com.example.platform.accounts.product.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record AccountProductRecord(
        UUID productId,
        String productCode,
        AccountProductType productType,
        String nameEn,
        String nameAr,
        String descriptionEn,
        String descriptionAr,
        Set<String> supportedCurrencies,
        BigDecimal minimumBalance,
        BigDecimal maximumBalance,
        AccountProductStatus status,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {
}
