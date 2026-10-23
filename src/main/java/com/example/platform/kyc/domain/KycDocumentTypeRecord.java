package com.example.platform.kyc.domain;

import java.util.Set;

import com.example.platform.customer.domain.CustomerType;

public record KycDocumentTypeRecord(
        String code,
        CustomerType appliesTo,
        String displayMessageKey,
        long maxFileSizeBytes,
        boolean requiresExpiryDate,
        Set<String> allowedMimeTypes,
        Set<String> requiredFields,
        Set<String> consistencyFields) {

    public boolean supports(CustomerType customerType) {
        return appliesTo == null || appliesTo == customerType;
    }
}
