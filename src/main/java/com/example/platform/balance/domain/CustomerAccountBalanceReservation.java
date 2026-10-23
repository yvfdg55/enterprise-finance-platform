package com.example.platform.balance.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CustomerAccountBalanceReservation(
        UUID reservationId,
        UUID accountId,
        BigDecimal amount,
        String currencyCode,
        String reasonCode,
        String sourceType,
        UUID sourceId,
        ReservationStatus status,
        UUID createdByUserId,
        Instant createdAt,
        Instant expiresAt,
        Instant releasedAt,
        Instant capturedAt,
        Instant expiredAt,
        UUID captureLedgerEntryId) {

    public enum ReservationStatus {
        ACTIVE,
        RELEASED,
        CAPTURED,
        EXPIRED
    }
}
