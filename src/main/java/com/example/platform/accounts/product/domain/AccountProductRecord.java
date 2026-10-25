package com.example.platform.accounts.product.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;

public record AccountProductRecord(
        UUID productId,
        String productCode,
        AccountProductType productType,
        String nameEn,
        String nameAr,
        String descriptionEn,
        String descriptionAr,
        Set<String> supportedCurrencies,
        Set<CustomerType> eligibleCustomerTypes,
        BigDecimal minimumBalance,
        BigDecimal maximumBalance,
        BigDecimal dailyCreditLimit,
        BigDecimal dailyDebitLimit,
        Integer dailyTransactionCountLimit,
        BigDecimal monthlyCreditLimit,
        BigDecimal monthlyDebitLimit,
        Integer monthlyTransactionCountLimit,
        AccountProductStatus status,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {

    public AccountProductRecord(UUID productId, String productCode, AccountProductType productType,
            String nameEn, String nameAr, String descriptionEn, String descriptionAr,
            Set<String> supportedCurrencies, Set<CustomerType> eligibleCustomerTypes,
            BigDecimal minimumBalance, BigDecimal maximumBalance, BigDecimal dailyCreditLimit,
            BigDecimal dailyDebitLimit, Integer dailyTransactionCountLimit, AccountProductStatus status,
            UUID createdByUserId, Instant createdAt, Instant updatedAt) {
        this(productId, productCode, productType, nameEn, nameAr, descriptionEn, descriptionAr,
                supportedCurrencies, eligibleCustomerTypes, minimumBalance, maximumBalance,
                dailyCreditLimit, dailyDebitLimit, dailyTransactionCountLimit, null, null, null,
                status, createdByUserId, createdAt, updatedAt);
    }
}
