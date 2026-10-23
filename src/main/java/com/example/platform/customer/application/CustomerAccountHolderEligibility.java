package com.example.platform.customer.application;

import java.util.UUID;

import com.example.platform.customer.domain.CustomerProfileStatus;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.identity.domain.IdentityUserStatus;

public record CustomerAccountHolderEligibility(
        UUID customerProfileId,
        UUID identityUserId,
        CustomerType customerType,
        CustomerProfileStatus profileStatus,
        IdentityUserStatus identityStatus) {
}
