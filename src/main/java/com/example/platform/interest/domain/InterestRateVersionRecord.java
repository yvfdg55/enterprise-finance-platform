package com.example.platform.interest.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record InterestRateVersionRecord(
        UUID rateVersionId, UUID productId, String currencyCode, int versionNo, String rateType,
        BigDecimal annualRate, String dayCountBasis, String accrualFrequency,
        LocalDate effectiveFrom, LocalDate effectiveTo, List<InterestRateTierRecord> tiers,
        UUID createdByUserId, Instant createdAt) {
}
