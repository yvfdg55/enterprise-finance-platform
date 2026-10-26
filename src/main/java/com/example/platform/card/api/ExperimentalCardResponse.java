package com.example.platform.card.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.card.domain.ExperimentalCardRecord;

public record ExperimentalCardResponse(
        UUID cardId,
        UUID customerAccountId,
        String cardType,
        String issuanceProviderCode,
        String cardReference,
        String lastFour,
        String currencyCode,
        String status,
        Instant issuedAt,
        Instant updatedAt,
        Instant cancelledAt) {
    public static ExperimentalCardResponse from(ExperimentalCardRecord card) {
        return new ExperimentalCardResponse(card.cardId(), card.customerAccountId(), card.cardType(),
                card.issuanceProviderCode(), card.cardReference(), card.lastFour(), card.currencyCode(), card.status().name(), card.issuedAt(),
                card.updatedAt(), card.cancelledAt());
    }
}
