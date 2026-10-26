package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.platform.payment.provider.DisabledPaymentProvider;
import com.example.platform.payment.provider.PaymentProviderResult.Status;
import org.junit.jupiter.api.Test;

class DisabledPaymentProviderTests {
    @Test
    void externalPaymentIsExplicitlyUnavailableUntilProviderIsConfigured() {
        var result = new DisabledPaymentProvider().createPayment(UUID.randomUUID(), new BigDecimal("1.00"),
                "USD", "payment-123", "opaque-digest");
        assertEquals(Status.UNAVAILABLE, result.status());
        assertEquals("PAYMENT_PROVIDER_UNAVAILABLE", result.safeFailureCode());
    }
}
