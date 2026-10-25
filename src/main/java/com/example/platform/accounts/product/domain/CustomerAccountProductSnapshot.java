package com.example.platform.accounts.product.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;

public record CustomerAccountProductSnapshot(
        UUID snapshotId,
        UUID accountId,
        UUID productId,
        String productCode,
        AccountProductType productType,
        String nameEn,
        String nameAr,
        String descriptionEn,
        String descriptionAr,
        BigDecimal minimumBalance,
        BigDecimal maximumBalance,
        BigDecimal dailyCreditLimit,
        BigDecimal dailyDebitLimit,
        Integer dailyTransactionCountLimit,
        BigDecimal monthlyCreditLimit,
        BigDecimal monthlyDebitLimit,
        Integer monthlyTransactionCountLimit,
        String currencyCode,
        CustomerType customerType,
        Instant capturedAt,
        UUID capturedByUserId) {

    public CustomerAccountProductSnapshot(UUID snapshotId, UUID accountId, UUID productId,
            String productCode, AccountProductType productType, String nameEn, String nameAr,
            String descriptionEn, String descriptionAr, BigDecimal minimumBalance, BigDecimal maximumBalance,
            BigDecimal dailyCreditLimit, BigDecimal dailyDebitLimit, Integer dailyTransactionCountLimit,
            String currencyCode, CustomerType customerType, Instant capturedAt, UUID capturedByUserId) {
        this(snapshotId, accountId, productId, productCode, productType, nameEn, nameAr, descriptionEn,
                descriptionAr, minimumBalance, maximumBalance, dailyCreditLimit, dailyDebitLimit,
                dailyTransactionCountLimit, null, null, null, currencyCode, customerType, capturedAt,
                capturedByUserId);
    }
}
