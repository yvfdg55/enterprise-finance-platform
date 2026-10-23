package com.example.platform.customer.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerProfileStatus;
import com.example.platform.customer.domain.CustomerType;

public record CustomerProfileResponse(
        UUID id,
        UUID identityUserId,
        CustomerType type,
        CustomerProfileStatus status,
        Instant createdAt,
        Instant updatedAt,
        IndividualDetails individual,
        CompanyDetails company) {

    public record IndividualDetails(String givenName, String familyName) {
    }

    public record CompanyDetails(String legalName, String displayName) {
    }
}
