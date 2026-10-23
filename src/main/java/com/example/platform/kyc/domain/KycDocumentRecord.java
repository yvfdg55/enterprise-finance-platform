package com.example.platform.kyc.domain;

import java.time.Instant;
import java.util.UUID;

public record KycDocumentRecord(
        UUID id,
        UUID caseId,
        String documentTypeCode,
        int version,
        String storageKey,
        String detectedMimeType,
        long fileSizeBytes,
        String sha256Hex,
        KycDocumentStatus status,
        UUID uploadedByUserId,
        Instant createdAt,
        Instant updatedAt) {
}
