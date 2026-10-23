package com.example.platform.identity.api;

import com.example.platform.identity.domain.IdentityLifecycleReason;
import com.example.platform.identity.domain.IdentityUserStatus;
import jakarta.validation.constraints.NotNull;

public record IdentityStatusChangeRequest(
        @NotNull IdentityUserStatus newStatus,
        @NotNull IdentityLifecycleReason reason) {
}
