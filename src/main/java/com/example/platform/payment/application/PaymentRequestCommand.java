package com.example.platform.payment.application;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentRequestCommand(
        UUID customerAccountId,
        BigDecimal amount,
        String currencyCode,
        String channelCode,
        String idempotencyKey,
        String requestFingerprint) {
}
