package com.example.platform.ledger.application;

import java.util.UUID;

import com.example.platform.ledger.domain.LedgerAccountType;

public record CreateLedgerAccount(
        String accountCode,
        LedgerAccountType accountType,
        UUID parentAccountId,
        String nameEn,
        String nameAr) {
}
