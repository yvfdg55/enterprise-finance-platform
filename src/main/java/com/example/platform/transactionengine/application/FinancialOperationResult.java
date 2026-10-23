package com.example.platform.transactionengine.application;

import java.util.UUID;

/** Result codes are bounded machine codes only; amounts and user-provided text are intentionally excluded. */
public record FinancialOperationResult(
        UUID ledgerEntryId,
        UUID reservationId,
        String resultCode) {
}
