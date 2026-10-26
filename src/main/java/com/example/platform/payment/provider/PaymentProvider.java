package com.example.platform.payment.provider;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Boundary for a licensed payment provider. Implementations must not be called from a DB transaction;
 * external attempts require an outbox/inbox and signed replay-safe callback flow.
 */
public interface PaymentProvider {
    String providerCode();

    PaymentProviderResult createPayment(UUID paymentId, BigDecimal amount, String currencyCode,
            String idempotencyKey, String opaquePayloadDigest);

    PaymentProviderResult queryPayment(UUID paymentId, String providerReference);

    PaymentProviderResult cancelPayment(UUID paymentId, String providerReference);
}
