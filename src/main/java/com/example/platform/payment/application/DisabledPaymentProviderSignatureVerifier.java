package com.example.platform.payment.application;

public class DisabledPaymentProviderSignatureVerifier implements PaymentProviderSignatureVerifier {
    @Override
    public boolean verify(String providerCode, String providerEventId, String payloadDigest, String signature) {
        return false;
    }
}
