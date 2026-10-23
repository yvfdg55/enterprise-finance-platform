package com.example.platform.privacy.domain;

import java.time.Instant;

public record PrivacyDataCategory(
        String categoryCode,
        DataClassification classification,
        boolean protectedFromDisposition,
        boolean active,
        Instant updatedAt) {
}
