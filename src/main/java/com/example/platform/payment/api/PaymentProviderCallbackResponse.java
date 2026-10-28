package com.example.platform.payment.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.payment.persistence.PaymentProviderInboxRepository;

public record PaymentProviderCallbackResponse(
        UUID inboxId,
        String providerCode,
        String providerEventId,
        String status,
        Instant receivedAt) {
    public static PaymentProviderCallbackResponse from(PaymentProviderInboxRepository.InboxRecord record) {
        return new PaymentProviderCallbackResponse(record.inboxId(), record.providerCode(),
                record.providerEventId(), record.status(), record.receivedAt());
    }
}
