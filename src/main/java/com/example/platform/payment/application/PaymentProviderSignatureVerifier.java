package com.example.platform.payment.application;

public interface PaymentProviderSignatureVerifier {
    boolean verify(String providerCode, String providerEventId, String payloadDigest, String signature);
}
