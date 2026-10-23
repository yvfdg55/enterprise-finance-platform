package com.example.platform.balance.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerAccountBalancePolicy(
        UUID policyId,
        UUID accountId,
        int version,
        boolean negativeBalanceAllowed,
        BigDecimal overdraftLimit,
        UUID workflowRequestId,
        UUID configuredByUserId,
        Instant createdAt) {
}
