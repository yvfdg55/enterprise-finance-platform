package com.example.platform.ledger.application;

import java.util.UUID;

/** In-process event only; it is not a public API or a financial transaction command. */
public record LedgerEntryPostedEvent(
        UUID entryId,
        String sourceCode,
        UUID sourceId,
        UUID reversalOfEntryId) {
}
