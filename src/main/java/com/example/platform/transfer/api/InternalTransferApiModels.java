package com.example.platform.transfer.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class InternalTransferApiModels {
    private InternalTransferApiModels() { }

    public record CreateRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @DecimalMin(value = "0.00000001") BigDecimal amount,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currencyCode,
            @NotNull @Size(min = 8, max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }

    public record Response(
            UUID transferId,
            UUID sourceAccountId,
            UUID destinationAccountId,
            BigDecimal amount,
            String currencyCode,
            String status,
            String failureCode,
            UUID sourceReservationId,
            UUID debitLedgerEntryId,
            UUID creditLedgerEntryId,
            Instant createdAt,
            Instant completedAt) { }
}
