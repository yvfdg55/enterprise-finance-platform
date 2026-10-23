package com.example.platform.kyc.domain;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;

public record KycCaseRecord(
        UUID id,
        UUID customerProfileId,
        UUID applicantUserId,
        CustomerType customerType,
        KycCaseStatus status,
        Instant createdAt,
        Instant updatedAt) {
}
