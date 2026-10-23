package com.example.platform.kyc.provider;

import java.math.BigDecimal;

public record IdentityVerificationResult(
        String providerCode,
        Status status,
        String source,
        BigDecimal confidence) {

    public enum Status {
        VERIFIED,
        REJECTED,
        UNAVAILABLE,
        NOT_CONFIGURED,
        FAILED
    }
}
