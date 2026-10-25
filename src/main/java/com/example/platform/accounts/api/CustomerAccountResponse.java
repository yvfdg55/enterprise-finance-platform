package com.example.platform.accounts.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.customer.domain.CustomerType;

public record CustomerAccountResponse(
        UUID accountId,
        String accountNumber,
        UUID customerProfileId,
        CustomerType accountType,
        UUID productId,
        UUID openingBranchId,
        UUID currentBranchId,
        String baseCurrency,
        UUID ledgerControlAccountId,
        CustomerAccountStatus status,
        UUID openingWorkflowRequestId,
        Instant createdAt,
        Instant updatedAt) {

    public static CustomerAccountResponse from(CustomerAccountRecord account) {
        return new CustomerAccountResponse(account.accountId(), account.accountNumber(),
                account.customerProfileId(), account.accountType(), account.productId(), account.openingBranchId(),
                account.currentBranchId(), account.baseCurrency(),
                account.ledgerControlAccountId(), account.status(), account.openWorkflowRequestId(),
                account.createdAt(), account.updatedAt());
    }
}
