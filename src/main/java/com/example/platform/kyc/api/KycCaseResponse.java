package com.example.platform.kyc.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.platform.kyc.domain.KycCaseRecord;

public record KycCaseResponse(
        UUID id,
        UUID customerProfileId,
        String status,
        Instant createdAt,
        Instant updatedAt,
        List<KycDocumentResponse> documents) {

    public static KycCaseResponse from(KycCaseRecord kycCase, List<KycDocumentResponse> documents) {
        return new KycCaseResponse(kycCase.id(), kycCase.customerProfileId(), kycCase.status().name(),
                kycCase.createdAt(), kycCase.updatedAt(), List.copyOf(documents));
    }
}
