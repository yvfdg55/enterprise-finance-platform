package com.example.platform.card.domain;

import java.time.Instant;
import java.util.UUID;

public record ExperimentalCardRecord(
        UUID cardId,
        UUID customerAccountId,
        UUID ownerIdentityUserId,
        String cardType,
        String issuanceProviderCode,
        String cardReference,
        String lastFour,
        String currencyCode,
        ExperimentalCardStatus status,
        String idempotencyKeyHash,
        String requestHash,
        UUID issuedByUserId,
        Instant issuedAt,
        Instant updatedAt,
        Instant cancelledAt) {
}
