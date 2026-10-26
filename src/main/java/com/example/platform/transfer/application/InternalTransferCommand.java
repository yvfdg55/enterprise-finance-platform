package com.example.platform.transfer.application;

import java.math.BigDecimal;
import java.util.UUID;

public record InternalTransferCommand(
        UUID sourceAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        String currencyCode,
        String idempotencyKey) {
}
