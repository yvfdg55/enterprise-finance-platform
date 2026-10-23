package com.example.platform.kyc.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.kyc.domain.KycDocumentRecord;

public record KycDocumentResponse(
        UUID id,
        UUID caseId,
        String documentTypeCode,
        int version,
        String detectedMimeType,
        long fileSizeBytes,
        String status,
        Instant createdAt,
        Instant updatedAt) {

    public static KycDocumentResponse from(KycDocumentRecord document) {
        return new KycDocumentResponse(document.id(), document.caseId(), document.documentTypeCode(), document.version(),
                document.detectedMimeType(), document.fileSizeBytes(), document.status().name(),
                document.createdAt(), document.updatedAt());
    }
}
