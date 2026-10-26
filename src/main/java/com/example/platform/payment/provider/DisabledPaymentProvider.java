package com.example.platform.payment.provider;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Component;

@Component
public class DisabledPaymentProvider implements PaymentProvider {
    public static final String CODE = "DISABLED";

    @Override
    public String providerCode() { return CODE; }

    @Override
    public PaymentProviderResult createPayment(UUID paymentId, BigDecimal amount, String currencyCode,
            String idempotencyKey, String opaquePayloadDigest) {
        return PaymentProviderResult.unavailable(CODE);
    }

    @Override
    public PaymentProviderResult queryPayment(UUID paymentId, String providerReference) {
        return PaymentProviderResult.unavailable(CODE);
    }

    @Override
    public PaymentProviderResult cancelPayment(UUID paymentId, String providerReference) {
        return PaymentProviderResult.unavailable(CODE);
    }
}
