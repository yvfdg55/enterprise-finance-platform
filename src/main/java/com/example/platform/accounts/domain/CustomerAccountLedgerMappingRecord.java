package com.example.platform.accounts.domain;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;

public record CustomerAccountLedgerMappingRecord(
        CustomerType accountType,
        String currencyCode,
        UUID ledgerControlAccountId,
        UUID configuredByUserId,
        Instant configuredAt) {
}
