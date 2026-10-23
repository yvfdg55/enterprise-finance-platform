package com.example.platform.ledger.domain;

import java.util.UUID;

public record LedgerIdempotencyRecord(String requestHash, UUID entryId) {
}
