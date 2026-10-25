package com.example.platform.accounts.domain;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;

public record CustomerAccountRecord(
        UUID accountId,
        String accountNumber,
        UUID customerProfileId,
        UUID ownerIdentityUserId,
        CustomerType accountType,
        UUID productId,
        UUID openingBranchId,
        UUID currentBranchId,
        String baseCurrency,
        UUID ledgerControlAccountId,
        CustomerAccountStatus status,
        UUID openWorkflowRequestId,
        UUID lastWorkflowRequestId,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt) {
}
