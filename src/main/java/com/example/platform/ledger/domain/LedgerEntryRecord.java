package com.example.platform.ledger.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LedgerEntryRecord(
        UUID entryId,
        String reference,
        LedgerEntryStatus status,
        String currencyCode,
        String sourceCode,
        UUID sourceId,
        String correlationId,
        String reasonCode,
        UUID createdByUserId,
        Instant createdAt,
        UUID postedByUserId,
        Instant postedAt,
        UUID reversalOfEntryId,
        List<LedgerLineRecord> lines) {

    public LedgerEntryRecord {
        lines = List.copyOf(lines);
    }
}
