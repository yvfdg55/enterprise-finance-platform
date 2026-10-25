package com.example.platform.accounts.product.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AccountProductChannelLimitRecord(
        UUID limitId,
        UUID productId,
        String channelCode,
        UUID branchId,
        String operationType,
        BigDecimal dailyCreditLimit,
        BigDecimal dailyDebitLimit,
        Integer dailyTransactionCountLimit,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {
}
