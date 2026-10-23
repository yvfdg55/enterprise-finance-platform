package com.example.platform.kyc.domain;

import java.util.UUID;

public record KycDocumentRequestRecord(
        UUID id,
        UUID caseId,
        String documentTypeCode,
        String reasonCode,
        String status) {
}
