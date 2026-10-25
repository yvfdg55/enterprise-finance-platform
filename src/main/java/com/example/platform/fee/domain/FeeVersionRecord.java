package com.example.platform.fee.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.UUID;

public record FeeVersionRecord(UUID feeVersionId, UUID productId, String currencyCode, String channelCode,
        String feeType, BigDecimal fixedAmount, BigDecimal percentageRate, BigDecimal minimumAmount,
        BigDecimal maximumAmount, int versionNo, LocalDate effectiveFrom, LocalDate effectiveTo,
        UUID createdByUserId, Instant createdAt) {}
