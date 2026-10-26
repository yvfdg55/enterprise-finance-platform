package com.example.platform.accounts.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.balance.domain.CustomerAccountBalanceReservation;

public record CustomerAccountReservationResponse(
        UUID reservationId,
        UUID accountId,
        BigDecimal amount,
        String currencyCode,
        String reasonCode,
        String sourceType,
        String status,
        Instant createdAt,
        Instant expiresAt,
        Instant releasedAt,
        Instant capturedAt,
        Instant expiredAt,
        UUID captureLedgerEntryId) {
    public static CustomerAccountReservationResponse from(CustomerAccountBalanceReservation reservation) {
        return new CustomerAccountReservationResponse(reservation.reservationId(), reservation.accountId(),
                reservation.amount(), reservation.currencyCode(), reservation.reasonCode(), reservation.sourceType(),
                reservation.status().name(), reservation.createdAt(), reservation.expiresAt(), reservation.releasedAt(),
                reservation.capturedAt(), reservation.expiredAt(), reservation.captureLedgerEntryId());
    }
}
