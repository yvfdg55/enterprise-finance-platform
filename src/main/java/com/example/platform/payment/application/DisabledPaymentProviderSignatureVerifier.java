package com.example.platform.payment.application;

import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Component
@ConditionalOnProperty(name = "payment.callbacks.signature-mode", havingValue = "disabled", matchIfMissing = true)
public class DisabledPaymentProviderSignatureVerifier implements PaymentProviderSignatureVerifier {
    @Override
    public boolean verify(String providerCode, String providerEventId, String payloadDigest, String signature) {
        return false;
    }
}
