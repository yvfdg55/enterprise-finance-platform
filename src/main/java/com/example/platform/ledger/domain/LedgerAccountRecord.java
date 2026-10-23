package com.example.platform.ledger.domain;

import java.time.Instant;
import java.util.UUID;

public record LedgerAccountRecord(
        UUID accountId,
        String accountCode,
        LedgerAccountType accountType,
        UUID parentAccountId,
        String nameEn,
        String nameAr,
        boolean active,
        UUID createdByUserId,
        Instant createdAt) {
}
