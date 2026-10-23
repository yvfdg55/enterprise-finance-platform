package com.example.platform.accounts.application;

import java.util.UUID;

/** Internal read port for lifecycle rules that must not invalidate active balance reservations. */
public interface CustomerAccountBalanceHoldQuery {
    boolean hasActiveReservations(UUID customerAccountId);
}
