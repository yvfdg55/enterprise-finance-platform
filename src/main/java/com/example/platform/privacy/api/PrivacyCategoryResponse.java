package com.example.platform.privacy.api;

import java.time.Instant;

import com.example.platform.privacy.domain.DataClassification;
import com.example.platform.privacy.domain.PrivacyDataCategory;

public record PrivacyCategoryResponse(String categoryCode, DataClassification classification,
        boolean protectedFromDisposition, boolean active, Instant updatedAt) {
    public static PrivacyCategoryResponse from(PrivacyDataCategory category) {
        return new PrivacyCategoryResponse(category.categoryCode(), category.classification(),
                category.protectedFromDisposition(), category.active(), category.updatedAt());
    }
}
