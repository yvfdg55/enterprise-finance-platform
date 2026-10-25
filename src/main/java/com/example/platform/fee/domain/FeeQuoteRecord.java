package com.example.platform.fee.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FeeQuoteRecord(UUID quoteId, UUID operationId, UUID accountId, UUID feeVersionId,
        String currencyCode, BigDecimal baseAmount, BigDecimal feeAmount, String status,
        Instant createdAt, UUID createdByUserId) {}
