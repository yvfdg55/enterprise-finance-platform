package com.example.platform.payment.provider;

public record PaymentProviderResult(
        Status status,
        String providerReference,
        String providerCode,
        String safeFailureCode) {
    public enum Status {
        ACCEPTED, PENDING, COMPLETED, DECLINED, CANCELLED, UNAVAILABLE
    }

    public static PaymentProviderResult unavailable(String providerCode) {
        return new PaymentProviderResult(Status.UNAVAILABLE, null, providerCode, "PAYMENT_PROVIDER_UNAVAILABLE");
    }
}
