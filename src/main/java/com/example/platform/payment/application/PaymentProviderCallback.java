package com.example.platform.payment.application;

import java.util.UUID;

public record PaymentProviderCallback(
        String providerCode,
        String providerEventId,
        UUID paymentId,
        String payloadDigest,
        String signature) {
}
