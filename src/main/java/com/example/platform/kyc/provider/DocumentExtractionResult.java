package com.example.platform.kyc.provider;

import java.math.BigDecimal;
import java.util.Map;

public record DocumentExtractionResult(
        String providerCode,
        Status status,
        Map<String, String> fields,
        BigDecimal confidence) {

    public enum Status {
        EXTRACTED,
        UNAVAILABLE,
        FAILED
    }

    public DocumentExtractionResult {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
