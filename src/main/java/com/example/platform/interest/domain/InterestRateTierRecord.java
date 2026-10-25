package com.example.platform.interest.domain;

import java.math.BigDecimal;
import java.util.UUID;

public record InterestRateTierRecord(UUID tierId, int tierOrder, BigDecimal lowerBalance,
        BigDecimal upperBalance, BigDecimal annualRate) {
}
