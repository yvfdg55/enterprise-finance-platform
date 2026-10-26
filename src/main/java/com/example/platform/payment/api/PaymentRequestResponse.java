package com.example.platform.payment.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.payment.domain.PaymentRequestRecord;

public record PaymentRequestResponse(
        UUID paymentId,
        UUID customerAccountId,
        UUID operationId,
        BigDecimal amount,
        String currencyCode,
        String channelCode,
        String status,
        String providerCode,
        String providerReference,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant failedAt,
        String failureCode) {
    public static PaymentRequestResponse from(PaymentRequestRecord payment) {
        return new PaymentRequestResponse(payment.paymentId(), payment.customerAccountId(), payment.operationId(),
                payment.amount(), payment.currencyCode(), payment.channelCode(), payment.status().name(),
                payment.providerCode(), payment.providerReference(), payment.createdAt(), payment.updatedAt(),
                payment.completedAt(), payment.failedAt(), payment.failureCode());
    }
}
