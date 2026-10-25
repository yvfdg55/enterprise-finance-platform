package com.example.platform.accounts.product.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.customer.domain.CustomerType;

public record AccountProductResponse(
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

    public static AccountProductResponse from(AccountProductRecord product) {
        return new AccountProductResponse(product.productId(), product.productCode(), product.productType(),
                product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(),
                product.supportedCurrencies(), product.eligibleCustomerTypes(), product.minimumBalance(), product.maximumBalance(),
                product.dailyCreditLimit(), product.dailyDebitLimit(), product.dailyTransactionCountLimit(),
                product.monthlyCreditLimit(), product.monthlyDebitLimit(), product.monthlyTransactionCountLimit(), product.status(),
                product.createdByUserId(), product.createdAt(), product.updatedAt());
    }
}
